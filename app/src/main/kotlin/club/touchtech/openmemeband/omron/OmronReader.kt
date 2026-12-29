package club.touchtech.openmemeband.omron

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.backup.DriveBackup
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.countOmron
import club.touchtech.openmemeband.health.countOmronOfOthers
import club.touchtech.openmemeband.health.forgetOmronOfOthers
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.omron.OmronFound
import club.touchtech.openmemeband.protocol.omron.OmronLock
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** How far a visit to a device is. */
internal sealed interface OmronStep {
    /** Waiting for it to call: somebody has to press its button. */
    data object Looking : OmronStep

    /** It answered. */
    data object Connecting : OmronStep

    /** Android asks the person whether to pair with it. It does on the first visit, and again if either of the two loses the pairing. */
    data object Asking : OmronStep

    data class Reading(val done: Int, val of: Int) : OmronStep
}

/** What came of a visit that a page waits for. */
internal sealed interface OmronEntry {
    /** It is the same device as before, so whose the measurements are was already known: the new ones are here. */
    data object In : OmronEntry

    /** All that the device keeps, of everybody in the house. It waits here, in memory only, until the person says which one they are. */
    class Who(internal val read: OmronRead, internal val device: String, internal val clockSet: Boolean) : OmronEntry {
        /** What was found for each person, counted from zero. */
        val people: Map<Int, OmronFound> get() = read.people
    }

    /** [name] is what the device calls itself, when it is another model. */
    class No(val trouble: OmronTrouble, val name: String? = null) : OmronEntry
}

/** Among [club.touchtech.openmemeband.features.SettingRecords.proven]: a measurement came from this one. */
internal val OmronModel.proof: String get() = if (this == OmronModel.SCALE) "omron_scale" else "omron_monitor"

/** The same, and it came because the device called, with nobody asking for it. */
internal val OmronModel.proofAlone: String get() = "${proof}_alone"

/**
 * Reads one of the two devices, once the person pairs it here. With none paired it never listens to anything. What goes wrong stays here, for
 * its own page to tell: the band, the history and the reminders wait for none of it.
 */
internal class OmronReader(
    val model: OmronModel,
    private val context: Context,
    private val store: HealthStore,
    private val air: OmronAir,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Instant = Instant::now,
) {
    data class State(
        /** The device took the key of this phone. */
        val paired: Boolean = false,
        /** Which of the device's people is the one of this phone, counted from zero. Null until somebody says it. */
        val person: Int? = null,
        /** What the device calls itself. */
        val name: String? = null,
        /** How far the reading that is going on is, asked for or not. Null when none is. */
        val step: OmronStep? = null,
        /** What stood in the way of the last reading. */
        val trouble: OmronTrouble? = null,
        /** When it was last read, Unix seconds. */
        val readAt: Long? = null,
        /** How many measurements came new then. Null when that was before the app was last opened. */
        val brought: Int? = null,
        /** In percent. */
        val battery: Int? = null,
        /** How many minutes its clock is ahead of the phone's, for the one whose clock can be read. */
        val clockAhead: Int? = null,
        /** Nobody has set its clock since its batteries were changed. */
        val clockUnset: Boolean = false,
        /** How many of those on the device are dated after today, and so aren't kept here. */
        val future: Int = 0,
        /** How many of those on the device can't be understood, or couldn't be read. */
        val spoiled: Int = 0,
        /** Whether it is read by itself whenever it calls. Only once the person says so. */
        val alone: Boolean = false,
        /** When it last called with nobody looking and couldn't be read, Unix seconds. Null once it was. */
        val missedAt: Long? = null,
    ) {
        /** Whether it can be read just by pressing its button. */
        val on: Boolean get() = paired && person != null
    }

    private val prefs = context.getSharedPreferences("omron", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(remembered())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Told [proof] when a measurement came from the device, and [proofAlone] when it came by itself. Given by the feature hub, which remembers both. */
    var onProof: (String) -> Unit = {}

    /** One at a time: the device has one link. Whoever comes next waits until the one before has said goodbye. */
    private val visit = Mutex()
    private var reading: Job? = null

    /** Whether somebody waits for [reading]: then Android may ask them, and what goes wrong is told. */
    @Volatile private var asked = false

    // --- what is remembered ---

    private fun kept(): JSONObject? = prefs.getString(model.name, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun remembered(): State = kept()?.run {
        State(
            paired = true,
            person = int("person"),
            name = optString("name").ifEmpty { null },
            trouble = OmronTrouble.entries.firstOrNull { it.name == optString("trouble") },
            readAt = if (has("read_at")) getLong("read_at") else null,
            battery = int("battery"),
            clockAhead = int("clock_ahead"),
            clockUnset = optBoolean("clock_unset"),
            future = optInt("future"),
            spoiled = optInt("spoiled"),
            alone = optBoolean("alone"),
            missedAt = if (has("missed_at")) getLong("missed_at") else null,
        )
    } ?: State()

    private fun JSONObject.int(key: String): Int? = if (has(key)) getInt(key) else null

    /** [device] is the [mark] of the one that all of it is about. */
    private fun remember(device: String, state: State) {
        val kept = JSONObject().put("device", device).put("person", state.person).put("name", state.name).put("trouble", state.trouble?.name).put("read_at", state.readAt)
            .put("battery", state.battery).put("clock_ahead", state.clockAhead).put("clock_unset", state.clockUnset).put("future", state.future).put("spoiled", state.spoiled)
            .put("alone", state.alone).put("missed_at", state.missedAt)
        prefs.edit { putString(model.name, kept.toString()) }
        _state.update { state.copy(step = it.step) }
    }

    private fun device(): String? = kept()?.optString("device")

    /**
     * Where the device that is paired calls from. Null when the phone can't open what it sealed, now or ever again. As soon as it opens, nobody is
     * asked to pair the device again for that.
     */
    suspend fun address(): String? = withContext(io) { OmronVault.open(context, model)?.address?.also { keyOpens() } }

    @Synchronized
    private fun keyOpens() {
        if (_state.value.trouble == OmronTrouble.NOT_KEPT) device()?.let { remember(it, _state.value.copy(trouble = null)) }
    }

    /** The key hasn't opened for so long that it may never do so again. The page asks the person to pair the device once more, until it does. */
    @Synchronized
    fun keyLost() {
        if (_state.value.trouble?.waitsForPerson != true) device()?.let { remember(it, _state.value.copy(trouble = OmronTrouble.NOT_KEPT, missedAt = null)) }
    }

    /** Whether it is the one that is paired that [near] calls. */
    fun knows(near: OmronNear): Boolean = device() == mark(near.address)

    /** Tells one device from another without its address, and the same way on any phone: a backup goes from one to the next. */
    private fun mark(address: String): String = MessageDigest.getInstance("SHA-256").digest(address.uppercase().encodeToByteArray()).toHexString().take(8)

    // --- pairing, and whose the measurements are ---

    /**
     * Gives a key to the device whose "P" is blinking and reads it. From then on it no longer opens to the app that it opened to before.
     * [told] says how it goes.
     */
    suspend fun pair(told: (OmronStep) -> Unit): OmronEntry = visiting {
        told(OmronStep.Looking)
        val near = waiting()
        told(OmronStep.Connecting)
        var taken = false
        try {
            pair(near, told) { taken = true }
        } catch (e: OmronError) {
            // On the first of all visits the link may fall while Android pairs. The device goes on blinking then, and the person has nothing to do.
            if (e.trouble != OmronTrouble.LOST || taken) throw e
            LogBook.i("$this: once more (${e.message})")
            pair(withTimeoutOrNull(AGAIN_MS) { air.calls().first { it.address == near.address && it.call?.waitsForApp != false } } ?: throw e, told) {}
        }
    }

    private suspend fun pair(near: OmronNear, told: (OmronStep) -> Unit, taken: () -> Unit): OmronEntry =
        connect(near.address, OmronErrand.PAIR, told).use { link -> pair(near, OmronSession(link, model, ::here), told, taken) }

    private suspend fun connect(address: String, errand: OmronErrand, told: (OmronStep) -> Unit): OmronLink =
        air.connect(address, errand) { asking ->
            // It would wait half a minute for an answer that nobody is there to give, and end as a no.
            if (asking && errand == OmronErrand.CALLED && !asked) throw OmronError(OmronTrouble.ASKS, "Android has to ask the person")
            told(if (asking) OmronStep.Asking else OmronStep.Connecting)
        }

    private suspend fun pair(near: OmronNear, session: OmronSession, told: (OmronStep) -> Unit, taken: () -> Unit): OmronEntry {
        val name = session.model()
        if (another(name)) throw OmronError(OmronTrouble.OTHER_MODEL, "it says that it is a $name", name)
        val paired = OmronVault.open(context, model)?.takeIf { it.address == near.address }
            ?: OmronVault.Paired(near.address, ByteArray(OmronLock.KEY_SIZE).also(SecureRandom()::nextBytes))
        val sealed = try {
            OmronVault.seal(paired)
        } catch (e: Exception) {
            throw OmronError(OmronTrouble.NOT_KEPT, "the phone couldn't seal the key (${e.javaClass.simpleName})")
        }
        val sealedBefore = OmronVault.sealed(context, model)
        val keptBefore = prefs.getString(model.name, null)
        val device = mark(near.address)
        session.pair(paired.key) {
            taken()
            synchronized(this) {
                OmronVault.keep(context, model, sealed)
                remember(device, (if (device() == device) remembered() else State(paired = true)).copy(name = name, trouble = null))
            }
        }
        LogBook.i("$this: paired")
        try {
            val person = _state.value.person
            val read = session.read(paired.key, person?.let(::listOf) ?: (0 until model.people).toList(), told)
            if (OmronModel.named(name) == null && read.people.values.let { all -> all.any { it.broken > 0 } && all.all { it.records.isEmpty() } }) {
                throw OmronError(OmronTrouble.OTHER_MODEL, "nothing in its memory can be understood", name)
            }
            val who = OmronEntry.Who(read, device, near.call?.clockSet != false)
            if (person == null) return who
            keep(currentCoroutineContext().job) { take(who, person) }
            return OmronEntry.In
        } catch (e: OmronError) {
            if (e.trouble != OmronTrouble.ANOTHER_KEY && e.trouble != OmronTrouble.OTHER_MODEL) throw e
            synchronized(this) {
                OmronVault.keep(context, model, sealedBefore)
                prefs.edit { putString(model.name, keptBefore) }
                _state.value = remembered()
            }
            throw if (e.trouble == OmronTrouble.ANOTHER_KEY) OmronError(OmronTrouble.NOT_WAITING, "it said yes to the key and didn't take it") else e
        }
    }

    /** Whether a device that goes by this [name] can't be read here as this [model]. */
    private fun another(name: String?): Boolean = name != null && (OmronModel.named(name)?.let { it != model } ?: OmronModel.isAnother(name))

    /** The first one to call that wants a new app. */
    private suspend fun waiting(): OmronNear {
        var isNear = false
        return listening { near ->
            val waits = near.call?.waitsForApp
            // A number for a name says nothing to people.
            if (waits == true && another(near.name)) throw OmronError(OmronTrouble.OTHER_MODEL, "another model is waiting", near.name?.takeUnless { it.startsWith("BLEsmart", ignoreCase = true) })
            val ours = OmronModel.named(near.name) == model
            if (ours) isNear = true
            // Of one that calls in an unknown form only its lock tells whether it waits.
            waits ?: ours
        } ?: throw if (isNear) OmronError(OmronTrouble.NOT_WAITING, "it is near, and isn't waiting for a new app") else notFound()
    }

    private suspend fun listening(wanted: (OmronNear) -> Boolean): OmronNear? = withTimeoutOrNull(LISTEN_MS) { air.calls().first(wanted) }

    private fun notFound() = OmronError(OmronTrouble.NOT_FOUND, "nobody called")

    /** Reads what the paired device keeps of everybody, for the person to say which one they are, or that they are another one. */
    suspend fun look(told: (OmronStep) -> Unit): OmronEntry = visiting {
        try {
            visit((0 until model.people).toList(), told)
        } catch (e: OmronError) {
            // The page has to know that reading it leads nowhere until it is paired again.
            if (e.trouble.unpaired) fail(currentCoroutineContext().job, e.trouble)
            throw e
        }
    }

    /** How many measurements that are here now go if [person] is picked: those of whoever was picked before on the same device. */
    suspend fun ofOthers(who: OmronEntry.Who, person: Int): Int = withContext(io) {
        runCatching { store.countOmronOfOthers(model, OmronOwner(who.device, person)) }.getOrDefault(0)
    }

    /** Keeps what is of [person], and nothing of anybody else. Returns what stood in the way, if anything did. */
    suspend fun choose(who: OmronEntry.Who, person: Int): OmronTrouble? = (visiting { keep(currentCoroutineContext().job) { take(who, person) }; OmronEntry.In } as? OmronEntry.No)?.trouble

    private suspend fun visiting(visit: suspend () -> OmronEntry): OmronEntry {
        stop()
        return withContext(io) {
            try {
                this@OmronReader.visit.withLock { visit() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OmronError) {
                LogBook.w("${this@OmronReader}: ${e.message}")
                OmronEntry.No(e.trouble, e.name)
            } catch (e: Exception) {
                // It is a page that waits for this, and with nobody to take the error the whole app would close. The message of a database's
                // error can have what was being stored in it.
                LogBook.w("${this@OmronReader}: ${e.javaClass.simpleName} while storing")
                OmronEntry.No(OmronTrouble.NOT_STORED)
            }
        }
    }

    /** Takes this phone's key to the device off it. What was measured stays. */
    suspend fun forget() = withContext(io) { drop() }

    @Synchronized
    internal fun drop() {
        stop()
        OmronVault.keep(context, model, null)
        prefs.edit { remove(model.name) }
        _state.value = State()
        LogBook.i("$this: forgotten")
    }

    // --- the readings ---

    /** Reads what is new, because the person asked. It goes on when they leave the page. Whoever asks during one gets that one. */
    @Synchronized
    fun readNow() {
        if (reading?.isActive == true) asked = true else begin(OmronStep.Looking, byHand = true) { read(it) }
    }

    /** Whether it is to be read by itself from now on, whenever it calls. That goes with the device: another one begins without it. */
    @Synchronized
    fun readAlone(on: Boolean) {
        device()?.let { remember(it, _state.value.copy(alone = on, missedAt = null)) }
    }

    /**
     * Reads the device that just called, though nobody asked for it. Returns how many measurements came new, null when it couldn't be read. What
     * goes wrong is told only where the person has to do something about it: the device calls again.
     */
    suspend fun readCalled(near: OmronNear): Int? {
        var new: Int? = null
        val visit = begin(OmronStep.Connecting, byHand = false) { new = read(it, near) } ?: return null
        visit.join()
        // Whoever stopped it doesn't want it to begin again at once.
        return if (visit.isCancelled) 0 else new
    }

    @Synchronized
    private fun begin(step: OmronStep, byHand: Boolean, read: suspend (Int) -> Unit): Job? {
        val person = _state.value.takeIf { it.on }?.person ?: return null
        // One that nobody asked for doesn't wait its turn: whoever is at the device now reads the same.
        if (reading?.isActive == true || !byHand && visit.isLocked) return null
        asked = byHand
        _state.update { it.copy(step = step) }
        return scope.launch(io, CoroutineStart.LAZY) { read(person) }.also {
            reading = it
            it.start()
        }
    }

    /** Leaves the reading that is going on, if one is. */
    @Synchronized
    fun stop() {
        reading?.cancel()
        reading = null
        _state.update { it.copy(step = null) }
    }

    /** Returns how many measurements came new, null when it couldn't be read. [called] is the call that it is read for, if it is for one. */
    private suspend fun read(person: Int, called: OmronNear? = null): Int? {
        val me = currentCoroutineContext().job
        fun told(step: OmronStep?) = synchronized(this) { if (reading === me) _state.update { it.copy(step = step) } }
        var new: Int? = null
        try {
            visit.withLock {
                val who = if (called == null) visit(listOf(person), ::told) else withTimeoutOrNull(ALONE_MS) { visit(listOf(person), ::told, called) }
                keep(me) { new = take(who ?: throw OmronError(OmronTrouble.SILENT, "it took too long"), person) }
                if (called != null && (new ?: 0) > 0) onProof(model.proofAlone)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OmronError) {
            LogBook.w("$this: not read (${e.message})")
            fail(me, e.trouble, noted = !asked)
        } catch (e: Exception) {
            LogBook.w("$this: ${e.javaClass.simpleName} while storing")
            fail(me, OmronTrouble.NOT_STORED, noted = !asked)
        } finally {
            told(null)
        }
        return new
    }

    /** With [noted], what the next call may mend isn't told as a trouble: only when it was is written down. */
    private suspend fun fail(me: Job, trouble: OmronTrouble, noted: Boolean = false) = keep(me) {
        val state = _state.value
        val after = if (noted && trouble.mendsItself) state.copy(missedAt = now().epochSecond) else state.copy(trouble = trouble, missedAt = null)
        device()?.let { remember(it, after) }
    }

    /** A visit to the device that is paired, which only has to be awake. One that has just [called] is. */
    private suspend fun visit(people: List<Int>, told: (OmronStep) -> Unit, called: OmronNear? = null): OmronEntry.Who {
        val paired = OmronVault.open(context, model) ?: throw OmronError(OmronTrouble.NOT_KEPT, "the key is gone")
        if (called == null) told(OmronStep.Looking)
        val near = called ?: listening { it.address == paired.address } ?: throw notFound()
        told(OmronStep.Connecting)
        val errand = if (called == null) OmronErrand.READ else OmronErrand.CALLED
        val read = connect(paired.address, errand, told).use { link -> OmronSession(link, model, ::here).read(paired.key, people, told) }
        return OmronEntry.Who(read, mark(paired.address), near.call?.clockSet != false)
    }

    private suspend fun OmronSession.read(key: ByteArray, people: List<Int>, told: (OmronStep) -> Unit) = read(key, people) { done, of -> told(OmronStep.Reading(done, of)) }

    /** Writes down what is of [person] in what was read. Returns how many of them are new. */
    private fun take(who: OmronEntry.Who, person: Int): Int {
        val found = who.people.getValue(person)
        val tomorrow = here().plusDays(1)
        val (future, records) = found.records.partition { it.reading.at > tomorrow }
        val owner = OmronOwner(who.device, person)
        var new = 0
        var gone = 0
        store.tx {
            gone = store.forgetOmronOfOthers(model, owner)
            new = store.putOmron(records, owner)
        }
        if (gone > 0) DriveBackup.get(context).onErased()
        val state = _state.value.copy(
            paired = true, person = person, trouble = null, readAt = now().epochSecond, brought = new, battery = who.read.battery ?: _state.value.battery,
            clockAhead = who.read.clockAhead?.toMinutes()?.toInt(), clockUnset = !who.clockSet, future = future.size, spoiled = found.broken + found.unread,
            missedAt = null,
        )
        remember(who.device, state)
        LogBook.i("$this: read, $new new of ${records.size}")
        if (new > 0) onProof(model.proof)
        return new
    }

    /** Writes down what [me] brought, unless it was stopped meanwhile. */
    private fun keep(me: Job, write: () -> Unit) = synchronized(this) {
        me.ensureActive()
        write()
    }

    /** The time on a clock beside the phone. The devices know no time zone. */
    private fun here(): LocalDateTime = LocalDateTime.ofInstant(now(), ZoneId.systemDefault())

    /** For the log. */
    override fun toString(): String = if (model == OmronModel.SCALE) "Omron scale" else "Omron monitor"

    /** Enough to tell from a diagnostic whether it is read right, and nothing of what it measured or of its address. */
    fun report(): List<String> {
        val state = _state.value
        val kept = store.countOmron(model)
        if (!state.paired) return listOf("$this: not paired" + if (kept > 0) "; $kept kept" else "")
        val device = listOfNotNull(
            state.name ?: "with no name",
            state.readAt?.let { "read ${(now().epochSecond - it) / 60} min ago" } ?: "never read",
            "nobody picked yet".takeIf { state.person == null },
            state.trouble?.let { "trouble ${it.name.lowercase()}" } ?: "no trouble",
            "reads by itself".takeIf { state.alone },
            state.missedAt?.let { "missed ${(now().epochSecond - it) / 60} min ago" },
            state.battery?.let { "battery $it%" },
            state.clockAhead?.let { "its clock is $it min off" },
            "its clock isn't set".takeIf { state.clockUnset },
        )
        val wrong = listOfNotNull("${state.spoiled} spoiled".takeIf { state.spoiled > 0 }, "${state.future} in the future".takeIf { state.future > 0 })
        return listOf("$this: ${device.joinToString()}${if (wrong.isEmpty()) "" else "; the last reading: ${wrong.joinToString()}"}; $kept kept")
    }

    private companion object {
        /** Time to go to the device and press its button. */
        const val LISTEN_MS = 60_000L

        /** For one that went away to call again. */
        const val AGAIN_MS = 20_000L

        /** For a visit that nobody waits for: Android lets a phone at rest work for no longer than a minute because of a call. */
        const val ALONE_MS = 45_000L
    }
}
