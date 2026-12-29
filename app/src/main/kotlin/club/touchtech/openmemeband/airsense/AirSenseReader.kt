package club.touchtech.openmemeband.airsense

import android.content.Context
import android.os.PowerManager
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.protocol.airsense.AirSenseName
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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

/** How far a visit to the machine is. */
internal sealed interface AirSenseStep {
    /** Waiting for it to call. */
    data object Looking : AirSenseStep

    /** It was heard, and the phone is getting through to it. */
    data object Connecting : AirSenseStep

    /** It shows a code for somebody to type here. */
    data object Code : AirSenseStep

    /** So many nights are here of all that it has something new of. Zero of zero while it tells which ones those are. */
    data class Reading(val done: Int, val of: Int) : AirSenseStep
}

/** Whoever has the machine in front of them, for what only they can tell while it is being paired. */
internal interface AirSenseOwner {
    /** Which of those that are [near] is theirs. Others may still show up. */
    suspend fun which(near: StateFlow<List<AirSenseNear>>): AirSenseNear

    /** The code that the machine shows now. Null when they want another one. */
    suspend fun code(): String?

    /** There was [trouble] with the code before. Returns when they are ready for another one. */
    suspend fun ready(trouble: AirSenseTrouble)
}

/**
 * Reads the nights that the person's AirSense 11 keeps, over Bluetooth, once they pair it here. With none paired it never listens to anything.
 * What goes wrong stays here, for its own page to tell: the band, the history and the reminders wait for none of it.
 */
internal class AirSenseReader(
    private val context: Context,
    private val store: HealthStore,
    private val air: AirSenseAir,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val pause: suspend (Long) -> Unit = { delayWithSleep(it) },
    private val now: () -> Instant = Instant::now,
) {
    data class State(
        /** The machine and this phone know each other. */
        val paired: Boolean = false,
        /** What it is, as in "AirSense 11 AutoSet". */
        val product: String? = null,
        /** How far the reading that is going on is. Null when none is. */
        val step: AirSenseStep? = null,
        /** What stood in the way of the last reading. */
        val trouble: AirSenseTrouble? = null,
        /** When it was last read to the end, Unix seconds. */
        val readAt: Long? = null,
        /** How many nights were new then, or longer than before. Null when that was before the app was last opened. */
        val brought: Int? = null,
        /** How many nights it still has more to tell of. */
        val left: Int = 0,
        /** It was read so soon after the mask came off that last night, or the end of it, may not have been written down yet. */
        val early: Boolean = false,
        /** By how many seconds its clock is ahead of the phone's. */
        val clockAhead: Int? = null,
        /** The first evening that it told of. From it to the last reading, an evening without a night here is one without the CPAP. */
        val toldFrom: LocalDate? = null,
    )

    /** Null with nothing paired. */
    private var memory: AirSenseMemory? = AirSenseMemory.of(context)
    private val _state = MutableStateFlow(shown(null))
    val state: StateFlow<State> = _state.asStateFlow()

    /** Told when what a night has adds up to what the machine says of it. Given by the feature hub, which remembers what has shown to work. */
    var onProof: () -> Unit = {}

    /** Whether the person is asleep now, as far as anybody knows: then the machine is left alone, and so is their night. */
    var asleep: () -> Boolean = { false }

    /** One at a time: the machine has one link. Whoever comes next waits until the one before has let go of it. */
    private val turn = Mutex()
    private var reading: Job? = null

    /** Whether somebody is waiting for what the reading that is going on brings, and not only the app. */
    private var asked = false

    /** Since when the mask is off, Unix seconds: since the person got up, or since the machine last answered that nobody has it on. 0 if nobody told, null while somebody has. */
    private var offSince: Long? = 0L

    /** Asleep, the phone would listen for hours instead of a minute, and leave the machine without an answer. */
    private val awake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:airsense").apply { setReferenceCounted(false) }

    private fun shown(brought: Int?): State =
        memory?.run { State(paired = true, product, trouble = trouble, readAt = readAt, brought = brought, left = left, early = early, clockAhead = clockAhead, toldFrom = toldFrom) } ?: State()

    private fun remember(now: AirSenseMemory, brought: Int? = _state.value.brought) {
        now.keep(context)
        memory = now
        _state.update { shown(brought).copy(step = it.step) }
    }

    // --- pairing ---

    /**
     * Pairs with the machine that [owner] has in front of them, and begins to read all that it keeps. [told] says how far it is. From the right code
     * on the machine opens to no other phone. Returns what stood in the way, and null once it is paired: the reading goes on then, whoever leaves.
     */
    suspend fun pair(owner: AirSenseOwner, told: (AirSenseStep) -> Unit): AirSenseTrouble? {
        stop()
        return withContext(io) {
            try {
                turn.withLock { pairing(owner, told) }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: AirSenseError) {
                LogBook.w("$this: not paired (${e.message})")
                e.trouble
            } catch (e: Exception) {
                // It is a page that waits for this, and with nobody to take the error the whole app would close.
                LogBook.w("$this: ${e.javaClass.simpleName} while pairing")
                AirSenseTrouble.NOT_STORED
            }
        }
    }

    private suspend fun pairing(owner: AirSenseOwner, told: (AirSenseStep) -> Unit) {
        // Before the machine gives the place of the phone that it knows to one that couldn't keep the key.
        sealing { AirSenseVault.check() }
        told(AirSenseStep.Looking)
        val near = theirs(owner)
        var link: AirSenseLink? = null
        try {
            while (true) {
                try {
                    val open = link?.takeIf { it.up } ?: run {
                        link?.close()
                        told(AirSenseStep.Connecting)
                        air.connect(near.address).also { link = it }
                    }
                    val session = AirSenseSession(open, now)
                    val code = session.askForCode()
                    told(AirSenseStep.Code)
                    val typed = owner.code() ?: continue
                    // Once it has the code it knows this phone and no other, so whoever leaves now doesn't undo it.
                    withContext(NonCancellable) {
                        val paired = AirSenseVault.Paired(near.address, near.name, null, session.pair(code, typed))
                        sealing { AirSenseVault.keep(context, paired) }
                        LogBook.i("${this@AirSenseReader}: paired")
                        synchronized(this@AirSenseReader) {
                            asked = true
                            remember(AirSenseMemory(), brought = null)
                            begin(AirSenseStep.Reading(0, 0), open) { me -> open.use { read(me, session, paired, near) } }
                        }
                        link = null
                    }
                    return
                } catch (e: AirSenseError) {
                    if (e.trouble !in ANOTHER_CODE) throw e
                    LogBook.w("$this: another code (${e.message})")
                    owner.ready(e.trouble)
                }
            }
        } finally {
            link?.close()
        }
    }

    private inline fun sealing(seal: () -> Unit) = try {
        seal()
    } catch (e: Exception) {
        throw AirSenseError(AirSenseTrouble.NOT_KEPT, "the phone couldn't seal the key (${e.javaClass.simpleName})")
    }

    /** The one that is near, or the one that [owner] says when there are more. */
    private suspend fun theirs(owner: AirSenseOwner): AirSenseNear = coroutineScope {
        val near = MutableStateFlow(emptyList<AirSenseNear>())
        val listening = launch { air.calls().collect { one -> near.update { it.with(one) } } }
        try {
            withTimeoutOrNull(LISTEN_MS) { near.first { it.isNotEmpty() } } ?: throw notFound()
            delay(OTHERS_MS)
            near.value.singleOrNull() ?: owner.which(near)
        } finally {
            listening.cancel()
        }
    }

    /** In the order in which they were first heard, and with the name that one may only say later. */
    private fun List<AirSenseNear>.with(one: AirSenseNear): List<AirSenseNear> {
        val before = firstOrNull { it.address == one.address } ?: return this + one
        return if (before.name == null && one.name != null) map { if (it === before) one else it } else this
    }

    private fun notFound() = if (air.isHeld()) AirSenseError(AirSenseTrouble.HELD, "another app has it") else AirSenseError(AirSenseTrouble.NOT_FOUND, "nobody called")

    /** Takes the machine off this phone. The nights stay. */
    suspend fun forget() = withContext(io) { drop() }

    @Synchronized
    private fun drop() {
        stop()
        AirSenseVault.clear(context)
        AirSenseMemory.clear(context)
        memory = null
        _state.value = State()
        LogBook.i("$this: forgotten")
    }

    // --- the readings ---

    /** Reads what is new, because the person asked. It goes on when they leave the page. Whoever asks during one gets that one. */
    @Synchronized
    fun readNow() {
        look()
        asked = true
    }

    private fun look() {
        if (memory == null || reading?.isActive == true) return
        asked = false
        begin(AirSenseStep.Looking, null) { me -> visit(me) }
    }

    /** Reads if it is time to: [opened] says that somebody just opened the app or woke up, and may be waiting for last night. */
    @Synchronized
    fun readIfDue(opened: Boolean = false) {
        if (memory?.let { due(it, opened) } == true) look()
    }

    /**
     * Whoever just woke up has last night brought without opening the app. The machine may still be on, or not have written the night down yet, or say
     * nothing for a while after it, so it is looked for a few times more. Nobody who fell asleep again is disturbed.
     */
    suspend fun lookForNight() {
        val up = now().epochSecond
        synchronized(this) { offSince = up }
        readIfDue(opened = true)
        for (wait in LOOK_AGAIN_MS) {
            pause(wait)
            synchronized(this) {
                val memory = memory ?: return
                if (asleep() || !memory.early && (memory.readAt ?: 0) >= up) return
                readIfDue(opened = true)
            }
        }
    }

    /** Nights that were here are gone, and nobody asked for that: all that the machine still has is read again. */
    @Synchronized
    fun lost() {
        val before = memory ?: return
        stop()
        remember(before.copy(from = null, readAt = null, triedAt = null))
        readIfDue()
    }

    private fun due(memory: AirSenseMemory, opened: Boolean): Boolean {
        if (memory.trouble?.unpaired == true || !opened && asleep()) return false
        // There is nothing new until the next night is over, and whoever has the mask on is left alone.
        if (memory.left == 0 && !memory.early && settled(memory)) return false
        val gap = when {
            memory.trouble == AirSenseTrouble.TREATING -> Duration.ofMinutes(if (opened) 5 else 15)
            // A phone that is out all day doesn't look for it every hour.
            memory.misses > 0 -> if (opened) Duration.ofMinutes(if (memory.misses < 3) 5 else 30) else Duration.ofHours(if (memory.misses < 3) memory.misses.toLong() else 6)
            memory.trouble != null || memory.left > 0 || memory.early -> if (opened) Duration.ofMinutes(5) else Duration.ofHours(1)
            // Last night isn't here, or they slept on since what is here was read.
            opened -> Duration.ofMinutes(if ((memory.newest ?: 0) < lastNight().toEpochDay() || (memory.readAt ?: 0) < (offSince ?: 0)) 5 else 30)
            else -> Duration.ofHours(3)
        }
        return now().epochSecond - (memory.triedAt ?: 0) !in 0 until gap.seconds
    }

    /** Whether last night can't change any more: it was read after the noon that ends the day of the machine. */
    private fun settled(memory: AirSenseMemory): Boolean =
        (memory.readAt ?: 0) >= lastNight().plusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** The evening that the last night that is over by now began on. */
    private fun lastNight(at: Instant = now()): LocalDate = MyAirSyncer.lastNight(at.atZone(ZoneId.systemDefault()))

    /** Leaves the reading that is going on, if one is. */
    @Synchronized
    fun stop() {
        reading?.cancel()
        reading = null
        at(null)
    }

    /** What the reading that is going on is doing, if one is. */
    private fun at(step: AirSenseStep?) {
        // From one step to the next, so that no reading that hangs keeps the phone awake all day.
        if (step != null) awake.acquire(STEP_MS) else if (awake.isHeld) awake.release()
        _state.update { it.copy(step = step) }
    }

    /** Begins a reading as soon as nobody else has the machine. The [link] that it was given is closed however it ends, also when it never began. */
    private fun begin(step: AirSenseStep, link: AirSenseLink?, visit: suspend (me: Job) -> Unit) {
        val job = scope.launch(io, CoroutineStart.LAZY) { reading(visit) }
        link?.let { job.invokeOnCompletion { _ -> it.close() } }
        reading = job
        at(step)
        job.start()
    }

    private suspend fun reading(visit: suspend (me: Job) -> Unit) {
        val me = currentCoroutineContext().job
        try {
            turn.withLock {
                keep(me) { remember(memory!!.copy(triedAt = now().epochSecond)) }
                visit(me)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AirSenseError) {
            LogBook.w("$this: not read (${e.message})")
            fail(me, e.trouble)
        } catch (e: Exception) {
            // The message of a database's error can have what was being stored in it.
            LogBook.w("$this: ${e.javaClass.simpleName} while storing")
            fail(me, AirSenseTrouble.NOT_STORED)
        } finally {
            told(me, null)
        }
    }

    /** A visit to the machine that is paired. */
    private suspend fun visit(me: Job) {
        val paired = AirSenseVault.open(context) ?: throw AirSenseError(AirSenseTrouble.NOT_KEPT, "the key is gone")
        // With its name it is heard with the screen off too.
        val name = paired.name ?: paired.serial?.let(AirSenseName::of)
        val near = withTimeoutOrNull(LISTEN_MS) { air.calls(name).first { it.address == paired.address || AirSenseName.isOf(it.name, paired.serial.orEmpty()) } } ?: throw notFound()
        told(me, AirSenseStep.Connecting)
        air.connect(near.address).use { link ->
            val session = AirSenseSession(link, now)
            session.open(paired.key)
            read(me, session, paired, near)
        }
    }

    private suspend fun read(me: Job, session: AirSenseSession, paired: AirSenseVault.Paired, near: AirSenseNear) {
        val brought = AirSenseVisit(session, store, Notes(me, paired, near), now).read { onProof() }
        keep(me) {
            val began = memory!!.triedAt ?: 0
            // Whoever sleeps as far as the band knows and has the mask off took it off only now.
            val early = asleep() || offSince.let { it == null || began < it + WRITTEN_S }
            offSince = offSince ?: began
            remember(memory!!.copy(trouble = null, misses = 0, readAt = now().epochSecond, early = early), brought)
        }
        LogBook.i("$this: read, $brought nights new or longer")
    }

    private fun fail(me: Job, trouble: AirSenseTrouble) = keep(me) {
        val away = trouble == AirSenseTrouble.NOT_FOUND || trouble == AirSenseTrouble.HELD
        if (trouble == AirSenseTrouble.TREATING) offSince = null
        remember(
            memory!!.let {
                // Whoever opens the app far from home, with last night already here, has nothing to do about it.
                val told = trouble.takeUnless { _ -> away && !asked && it.left == 0 && hasLastNight(it) }
                it.copy(trouble = told, misses = if (away) it.misses + 1 else 0)
            },
        )
    }

    /** Whether it was read to the end since last night was over. */
    private fun hasLastNight(memory: AirSenseMemory): Boolean = memory.readAt?.let { lastNight(Instant.ofEpochSecond(it)) == lastNight() } == true

    /** What the visit of [me] writes down, for the machine that is [paired] and calls itself as it does [near]. */
    private inner class Notes(private val me: Job, private val paired: AirSenseVault.Paired, private val near: AirSenseNear) : AirSenseNotes {
        override val memory: AirSenseMemory get() = synchronized(this@AirSenseReader) { this@AirSenseReader.memory ?: AirSenseMemory() }

        override fun keep(change: (AirSenseMemory) -> AirSenseMemory, write: () -> Unit) = this@AirSenseReader.keep(me) {
            write()
            remember(change(memory))
        }

        override fun isNumbered(serial: String) {
            val name = near.name ?: paired.name
            if (paired.serial == serial && paired.address == near.address && paired.name == name) return
            // What is there opens it all the same, if the phone can't seal this now.
            this@AirSenseReader.keep(me) { runCatching { AirSenseVault.keep(context, AirSenseVault.Paired(near.address, name, serial, paired.key)) } }
        }

        override fun told(step: AirSenseStep) = told(me, step)
    }

    /** Writes down what [me] brought, unless it was stopped meanwhile. */
    private fun keep(me: Job, write: () -> Unit) = synchronized(this) {
        me.ensureActive()
        write()
    }

    private fun told(me: Job, step: AirSenseStep?) = synchronized(this) { if (reading === me) at(step) }

    /** For the log. */
    override fun toString(): String = "AirSense"

    /** Enough to tell from a diagnostic whether it is read right, and nothing of what it measured or of which machine it is. */
    @Synchronized
    fun report(): List<String> {
        val memory = memory ?: return listOf("$this: not paired")
        val refused = memory.logs.filterValues { !it }.keys
        val how = listOfNotNull(
            memory.product ?: "with no name",
            memory.version?.let { "version $it" },
            memory.readAt?.let { "read ${(now().epochSecond - it) / 60} min ago" } ?: "never read to the end",
            memory.trouble?.let { "trouble ${it.name.lowercase()}" } ?: "no trouble",
            "not near ${memory.misses} times in a row".takeIf { memory.misses > 0 },
            memory.clockAhead?.let { "its clock is $it s off" },
            "${memory.left} nights to come".takeIf { memory.left > 0 },
        )
        return listOf(
            "$this: ${how.joinToString()}" + (if (refused.isEmpty()) "" else "; it doesn't give ${refused.joinToString()}") + (memory.doubts?.let { "; the last reading: $it" } ?: ""),
        )
    }

    companion object {
        /** Among [club.touchtech.openmemeband.features.SettingRecords.proven]: what a night has added up to what the machine said of it. */
        const val PROOF = "airsense"

        /** The first evening from which on an evening without a night here is one without the CPAP, as the machine told of each day. */
        fun readFrom(context: Context): LocalDate? = AirSenseMemory.of(context)?.toldFrom

        /** Another history took the place of the one here, which may lack what the machine told since that one. */
        fun historyReplaced(context: Context) {
            AirSenseMemory.of(context)?.copy(from = null, readAt = null)?.keep(context)
        }

        /** Time for the machine to call. It can be silent for a while after a night. */
        private const val LISTEN_MS = 60_000L

        /** After somebody woke up, one after the other. A while after the last of them it is an ordinary morning. */
        private val LOOK_AGAIN_MS = listOf(6L, 10L, 16L, 30L).map { it * 60_000 }

        /** In seconds: by so long after the mask came off the machine has the night written down. It takes about one minute. */
        private const val WRITTEN_S = 5 * 60L

        /** More than a month of nights takes. */
        private const val STEP_MS = 10 * 60_000L

        /** For another one to call too. */
        private const val OTHERS_MS = 3_000L

        /** What another code gets past. */
        private val ANOTHER_CODE = setOf(AirSenseTrouble.WRONG_CODE, AirSenseTrouble.LATE_CODE, AirSenseTrouble.LOST)
    }
}
