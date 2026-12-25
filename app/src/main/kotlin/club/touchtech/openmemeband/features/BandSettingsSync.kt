package club.touchtech.openmemeband.features

import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SettingValues
import club.touchtech.openmemeband.protocol.features.SpO2Frequency
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingPause
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Health monitoring, raise to wake and sleep mode, as the band reports them. Values are the raw
 * bytes the band sent; the UI reads them with the typed views and writes back patched copies.
 * What the band answers is remembered per band in [support], so settings it doesn't offer stay
 * hidden from the start of the next session.
 */
class BandSettingsSync(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val support: BandSupport,
    private val memory: SettingMemory? = null,
    private val capabilities: () -> BandCapabilities?,
) {
    private val _values = MutableStateFlow<Map<SettingKind, ByteArray>>(emptyMap())
    val values: StateFlow<Map<SettingKind, ByteArray>> = _values.asStateFlow()

    /** Refused this session (status 1, or the capability word says the band has no such thing). */
    private val refused = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Never answered this session, after every try. */
    private val silent = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Settings that went unanswered this session (shown with "Try again" when the band answered them before). */
    val noAnswer: StateFlow<Set<SettingKind>> = silent.asStateFlow()

    /** Settings the band said no to, now or in an earlier session. */
    val saidNo: StateFlow<Set<SettingKind>> = combine(refused, support.known) { now, known ->
        SettingKind.entries.filter { it in now || known[BandSupport.setting(it)] == false }.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Reads still waiting for an answer, each with its give-up timer. */
    private val waiting = ConcurrentHashMap<SettingKind, Job>()

    /** A write the band hasn't settled yet. [before] is what to go back to if it says no. [rhythm] as in [unanswered]. */
    private class Pending(val before: ByteArray?, val after: ByteArray, val rhythm: Boolean?) {
        /** The band acknowledged it (or had its time to): what it sends from now on is newer than the write. */
        @Volatile var answered = false
        @Volatile var timer: Job? = null
    }

    private val pending = ConcurrentHashMap<SettingKind, Pending>()

    /**
     * The writes of each setting that the band hasn't answered yet, oldest first. An answer doesn't say which one it means: taken
     * in the order the writes went out, only the last answer is about the last write. Of each is kept the choice about the irregular
     * rhythm that went with it, if any: see [writeRhythm].
     */
    private val unanswered = ConcurrentHashMap<SettingKind, List<Boolean?>>()

    /** A change made here to the [touched] fields, kept while the band is asked what it has by now. [shown] is what it was made on, as last read. */
    private class Held(val shown: ByteArray, val asked: ByteArray, val touched: Set<Int>) {
        var timer: Job? = null
    }

    /** Also the lock for it: the answer, the end of the wait and one more change can come at the same time. */
    private val held = ConcurrentHashMap<SettingKind, Held>()

    /** When each setting was last asked for, and when the band last said what it is, by the clock that counts the phone's sleep too. */
    private val askedAt = ConcurrentHashMap<SettingKind, Long>()
    private val saidAt = ConcurrentHashMap<SettingKind, Long>()

    /**
     * Settings to hide: not answered this session, and either refused (now or in an earlier
     * session) or silent now without ever having answered. A setting the band answered before
     * stays shown through a silent session; some models don't have every setting and ignore
     * those reads.
     */
    val unsupported: StateFlow<Set<SettingKind>> = combine(_values, refused, silent, support.known) { values, no, quiet, known ->
        SettingKind.entries.filter { k ->
            val memory = known[BandSupport.setting(k)]
            k !in values && (k in no || memory == false || (k in quiet && memory != true))
        }.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Settings the band has neither told nor turned down yet on this connection: they can still come. */
    val unknown: StateFlow<Set<SettingKind>> = combine(_values, saidNo, silent) { values, no, quiet ->
        SettingKind.entries.toSet() - values.keys - no - quiet
    }.stateIn(scope, SharingStarted.Eagerly, SettingKind.entries.toSet())

    /**
     * Reads every setting, one at a time. In one burst after login the second of 2/44, 2/24 and of 17/0, 17/8 went
     * unanswered, but a Band 10 never answers 2/24 and 17/8, not even alone. So nothing shows that it drops requests
     * sent together; the gap only makes sure of it.
     */
    fun refreshAll(then: () -> Unit = {}) {
        scope.launch {
            SettingKind.entries.forEach {
                refresh(it)
                delay(READ_SPACING_MS)
            }
            then()
        }
    }

    /** "Try again" from the screen: forget the earlier silence and ask once more. */
    fun retry(kind: SettingKind) {
        silent.update { it - kind }
        refresh(kind)
    }

    /** A setting this band refused before gets one try per session, so it can come back if a firmware update adds it. */
    fun refresh(kind: SettingKind) = read(kind, attempt = if (support.known.value[BandSupport.setting(kind)] == false) MAX_ATTEMPTS else 1)

    /**
     * Reads once more those of [kinds] that the band has answered, one at a time. It has menus of its own for them and says
     * nothing when one is changed there. One it answers on other days and was silent about on this connection comes back too.
     */
    fun readAgain(kinds: Collection<SettingKind> = SettingKind.entries) {
        scope.launch {
            kinds.forEach { kind ->
                val answers = kind in _values.value || (kind in silent.value && support.known.value[BandSupport.setting(kind)] == true)
                // What was written is read back by itself, and several cards of a page can be about the same message.
                if (!answers || pending.containsKey(kind) || held.containsKey(kind) || !claim(kind)) return@forEach
                connection.send(DeviceSettings.request(kind), "read ${kind.name.lowercase()}", quiet = true)
                delay(READ_SPACING_MS)
            }
        }
    }

    /** Whether [kind] was asked for and the band can still tell it. */
    private fun isComing(kind: SettingKind): Boolean {
        val asked = askedAt[kind] ?: return false
        return asked >= (saidAt[kind] ?: 0) && SystemClock.elapsedRealtime() - asked < READ_TIMEOUT_MS
    }

    /** False when [kind] was asked for a moment ago. */
    private fun claim(kind: SettingKind): Boolean {
        val now = SystemClock.elapsedRealtime()
        var free = false
        askedAt.compute(kind) { _, last -> if (last == null || now - last >= ASK_GAP_MS) now.also { free = true } else last }
        return free
    }

    /**
     * Developer probe: reads [kinds] again one at a time, even ones the capability word rules out,
     * so the log shows each answer (a value, a status code, or silence). Reads only.
     */
    fun probe(kinds: List<SettingKind>) {
        scope.launch {
            kinds.forEach { kind ->
                LogBook.i("Probe: reading ${kind.name.lowercase()}")
                refused.update { it - kind }
                silent.update { it - kind }
                read(kind, attempt = 1, probing = true)
                delay(PROBE_SPACING_MS)
            }
            LogBook.i(
                "Probe done: answered ${kinds.filter { it in _values.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
                    "refused ${kinds.filter { it in refused.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
                    "no answer ${kinds.filter { it in silent.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
            )
        }
    }

    private fun read(kind: SettingKind, attempt: Int, probing: Boolean = false) {
        if (!probing && support.never(BandSupport.setting(kind))) {
            refused.update { it + kind }
            return
        }
        if (!probing && kind == SettingKind.ALWAYS_ON_DISPLAY && capabilities()?.alwaysOnDisplay == false) {
            // Always-on display needs this bit (spec-display-layout.md §1).
            if (kind !in refused.value) LogBook.i("No always-on display bit in the band's capabilities; not reading it")
            refused.update { it + kind }
            return
        }
        if (!connection.send(DeviceSettings.request(kind), "read ${kind.name.lowercase()}" + if (attempt > 1) " (retry)" else "")) return
        askedAt[kind] = SystemClock.elapsedRealtime()
        if (kind in _values.value) return // a re-read after a write; the old value stays on screen meanwhile
        waiting.put(
            kind,
            scope.launch {
                delay(READ_TIMEOUT_MS)
                if (kind in _values.value) return@launch
                if (attempt < MAX_ATTEMPTS) {
                    waiting.remove(kind)
                    read(kind, attempt + 1, probing)
                    return@launch
                }
                waiting.remove(kind)
                LogBook.i("No answer for ${kind.name.lowercase()} after $attempt tries")
                silent.update { it + kind }
                // Never answered on this band: hide it from the start next time (one read per session still checks).
                if (support.known.value[BandSupport.setting(kind)] != true) support.record(BandSupport.setting(kind), offered = false)
            },
        )?.cancel()
    }

    fun onDisconnected() {
        waiting.values.forEach { it.cancel() }
        waiting.clear()
        pending.values.forEach { it.timer?.cancel() }
        pending.clear()
        unanswered.clear()
        synchronized(held) {
            held.values.forEach { it.timer?.cancel() }
            held.clear()
        }
        askedAt.clear()
        saidAt.clear()
        _values.value = emptyMap()
        refused.value = emptySet()
        silent.value = emptySet()
    }

    /**
     * Writes [raw] (the band's bytes with changes patched in) and shows it right away. The value is
     * then read back: [SettingMemory] says whether the band kept it, refused it or never answered.
     *
     * The whole message goes out, and the band doesn't tell when another part of it was changed on the wrist: from an old
     * reading, that would be undone. So the band is asked first, unless it has just said what it has, and only what was
     * changed here goes into its answer.
     */
    fun write(kind: SettingKind, raw: ByteArray): Boolean {
        synchronized(held) {
            val shown = _values.value[kind]
            val old = madeOn(kind, shown)
            val out = if (old != null) hold(kind, old, raw) else send(kind, shown, raw)
            if (out) memory?.sent(BandSupport.setting(kind), shown?.toHexString(), raw.toHexString())
            return out
        }
    }

    /**
     * [write] with [change] made to what the setting is at this moment. What a page drew may be one change older, made there or on
     * the wrist, and would undo it. False when the band hasn't told the setting, or is out of reach.
     */
    fun change(kind: SettingKind, change: (ByteArray) -> ByteArray): Boolean = synchronized(held) {
        _values.value[kind]?.let { write(kind, change(it)) } ?: false
    }

    /**
     * Turns the check for an irregular heart rhythm on or off, on a band that takes it and never tells whether it is on. It has no
     * message of its own: it goes with the other heart rate settings, as the band has them, and from then on with every change of
     * theirs. What is shown of them stays as the band tells it; the choice is only in [memory]. False when the band is out of reach,
     * or hasn't told those settings yet.
     */
    fun writeRhythm(on: Boolean): Boolean {
        val kind = SettingKind.HEART_RATE
        val memory = memory ?: return false
        synchronized(held) {
            val shown = _values.value[kind] ?: return false
            val old = madeOn(kind, shown)
            val out = if (old != null) hold(kind, old, shown) else send(kind, shown, shown, rhythm = on)
            if (out) memory.chose(IRREGULAR_RHYTHM, before = (rhythm ?: false).toString(), on.toString())
            return out
        }
    }

    /** The last choice about the irregular rhythm, or null when nobody made one. */
    private val rhythm: Boolean? get() = memory?.records?.value?.chosen(IRREGULAR_RHYTHM)?.toBoolean()

    /** [raw] as it goes to the band, with [rhythm] in it when the band doesn't tell that itself. */
    private fun outgoing(kind: SettingKind, raw: ByteArray, rhythm: Boolean?): Pair<ByteArray, Boolean?> {
        val own = rhythm?.takeIf { kind == SettingKind.HEART_RATE && IrregularRhythmSettings.read(raw) == null }
        return (if (own != null) IrregularRhythmSettings(own).applyTo(raw) else raw) to own
    }

    /** A choice about the irregular rhythm that nobody answered goes out again, on top of what the band has now. */
    private fun sendOwedRhythm(raw: ByteArray) {
        if (IrregularRhythmSettings.read(raw) != null || memory?.records?.value?.owed(IRREGULAR_RHYTHM) == null) return
        if (send(SettingKind.HEART_RATE, raw, raw)) memory.sentAgain(IRREGULAR_RHYTHM)
    }

    /** What a change was made on, when the band has to be asked first what it has. */
    private fun madeOn(kind: SettingKind, shown: ByteArray?): ByteArray? =
        held[kind]?.shown ?: shown?.takeUnless { pending.containsKey(kind) || justSaid(kind) }

    private fun justSaid(kind: SettingKind): Boolean = saidAt[kind]?.let { SystemClock.elapsedRealtime() - it < FRESH_MS } == true

    /** Keeps [asked], made on [shown], until the band says what it has. One more change before that takes the place of the first, and includes it. */
    private fun hold(kind: SettingKind, shown: ByteArray, asked: ByteArray): Boolean {
        val early = held[kind]
        if (early == null && !connection.send(DeviceSettings.request(kind), "read ${kind.name.lowercase()} before a change")) return false
        early?.timer?.cancel()
        val change = Held(shown, asked, early?.touched.orEmpty() + SettingValues.changed(early?.asked ?: shown, asked))
        held[kind] = change
        _values.update { it + (kind to asked) }
        change.timer = scope.launch {
            delay(ASK_FIRST_MS)
            release(kind, change, now = null)
        }
        return true
    }

    /** Sends [change] on top of what the band has [now], or as it is when it didn't say. */
    private fun release(kind: SettingKind, change: Held, now: ByteArray?) {
        synchronized(held) {
            if (!held.remove(kind, change)) return
            change.timer?.cancel()
            val base = now ?: change.shown
            val raw = SettingValues.rebase(change.shown, change.asked, base, change.touched)
            if (send(kind, base, raw) && !base.contentEquals(change.shown)) memory?.moved(BandSupport.setting(kind), base.toHexString(), raw.toHexString())
        }
    }

    private fun send(kind: SettingKind, shown: ByteArray?, raw: ByteArray, rhythm: Boolean? = this.rhythm): Boolean {
        val (out, own) = outgoing(kind, raw, rhythm)
        if (!connection.send(DeviceSettings.write(kind, out), "write ${kind.name.lowercase()}")) return false
        unanswered.merge(kind, listOf(own), List<Boolean?>::plus)
        val earlier = pending[kind]
        val write = Pending(before = if (earlier != null) earlier.before else shown, after = raw, rhythm = own)
        pending[kind] = write
        earlier?.timer?.cancel()
        _values.update { it + (kind to raw) }
        // No answer will come to what is taken without a word. A reading asked for before says nothing of the write, though.
        val firstWait = if (kind in WITHOUT_A_WORD && !isComing(kind)) READ_SPACING_MS else READ_TIMEOUT_MS
        write.timer = scope.launch {
            // Normally the acknowledgement starts the read-back; without one, ask anyway.
            repeat(MAX_ATTEMPTS) { attempt ->
                delay(if (attempt == 0) firstWait else READ_TIMEOUT_MS)
                unanswered -= kind
                write.answered = true
                refresh(kind)
            }
            delay(READ_TIMEOUT_MS)
            if (pending.remove(kind, write)) {
                LogBook.i("Sent ${kind.name.lowercase()}, but the band never confirmed it")
                // Show what the band last said, not what was asked of it.
                write.before?.let { old -> _values.update { it + (kind to old) } }
                memory?.ended(BandSupport.setting(kind), SettingOutcome.NO_REPLY)
            }
        }
        return true
    }

    /**
     * A Band 10 goes through a write field by field and stops at the first it can't use. Then it says no, and still tells as its own
     * what it went through, though it doesn't go by it. All of [old] again puts that right, whatever it says to it.
     */
    private fun putBack(kind: SettingKind, old: ByteArray) {
        val (out, own) = outgoing(kind, old, rhythm)
        if (connection.send(DeviceSettings.write(kind, out), "write ${kind.name.lowercase()} as it was")) unanswered.merge(kind, listOf(own), List<Boolean?>::plus)
    }

    /**
     * Whether the low oxygen alert that the band tells in [raw] is one it doesn't go by. Until December 2026 the app turned it
     * on without a limit, and took the band's no for a yes. Sent once more, with the limit the band tells, it works; and with that
     * the last change has a limit.
     */
    private fun leftHalfOn(kind: SettingKind, raw: ByteArray): Boolean {
        if (kind != SettingKind.SPO2 || !SpO2Settings.read(raw).lowAlert || SpO2Settings.alertWithoutLimit(raw)) return false
        val last = memory?.records?.value?.lastChange(BandSupport.setting(kind)) ?: return false
        return SpO2Settings.alertWithoutLimit(last.after.hexToByteArray())
    }

    /** What the band said about a setting, for the record. Splits the settings that share one message. A change that hasn't gone out yet stays open: this is no answer to it. */
    private fun remember(kind: SettingKind, raw: ByteArray) {
        memory?.read(
            BandSupport.setting(kind),
            raw.toHexString(),
            settles = !held.containsKey(kind),
            same = { a, b -> SettingValues.same(kind, a.hexToByteArray(), b.hexToByteArray()) },
            proves = { before, after -> proven(kind, before?.hexToByteArray(), after.hexToByteArray()) },
        )
    }

    private fun proven(kind: SettingKind, before: ByteArray?, after: ByteArray): Set<String> {
        val key = BandSupport.setting(kind)
        if (before == null) return setOf(key)
        val part = when (kind) {
            SettingKind.HEART_RATE -> IRREGULAR_RHYTHM.takeIf { IrregularRhythmSettings.read(before) != IrregularRhythmSettings.read(after) }
            SettingKind.SPO2 -> SPO2_FREQUENCY.takeIf { SpO2Frequency.read(before) != SpO2Frequency.read(after) }
            SettingKind.STANDING -> STANDING_PAUSE.takeIf { StandingPause.read(before) != StandingPause.read(after) }
            else -> null
        }
        return setOfNotNull(key, part)
    }

    /**
     * Erases the band, pairing included (spec-band-settings-extra.md §4). Returns false when not connected.
     */
    fun eraseAndUnpair(): Boolean = connection.send(DeviceSettings.eraseAndUnpair(), "erase and unpair")

    /** Sends the phone's language; returns the code sent, or null when not connected. */
    fun matchPhoneLanguage(): String? {
        val code = phoneLanguage()
        return code.takeIf { connection.send(DeviceSettings.language(code), "language $code") }
    }

    /** The shape the band expects: lowercase language and country, e.g. `en_in`. */
    fun phoneLanguage(): String {
        val locale = Locale.getDefault()
        return listOf(locale.language, locale.country).filter { it.isNotEmpty() }.joinToString("_").lowercase(Locale.ROOT)
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.Setting -> synchronized(held) {
                // Only keep bytes the screens can read; a malformed setting would crash them.
                waiting.remove(event.kind)?.cancel()
                if (!SettingValues.readable(event.kind, event.raw)) return LogBook.w("Band sent an unreadable ${event.kind.name.lowercase()} setting")
                saidAt[event.kind] = SystemClock.elapsedRealtime()
                val write = pending[event.kind]
                // Asked for before the write went out: it says nothing about the write. A difference that doesn't count, as the limit of
                // an alert that is off, tells that as well as any other.
                if (write != null && !write.answered && SettingValues.changed(write.after, event.raw).isNotEmpty()) return
                if (write != null && pending.remove(event.kind, write)) write.timer?.cancel()
                val change = held[event.kind]
                val first = event.kind !in _values.value
                // Before the answer is told: who waits for it looks here for what the band has. The same array while nothing
                // changed, so that what is being edited on an open page stays as it is.
                if (change == null) _values.update { if (it[event.kind].contentEquals(event.raw)) it else it + (event.kind to event.raw) }
                remember(event.kind, event.raw)
                if (change != null) {
                    release(event.kind, change, now = event.raw)
                } else {
                    if (leftHalfOn(event.kind, event.raw)) write(event.kind, event.raw)
                    // Once for each connection.
                    if (first && event.kind == SettingKind.HEART_RATE) sendOwedRhythm(event.raw)
                }
                refused.update { it - event.kind }
                silent.update { it - event.kind }
                support.record(BandSupport.setting(event.kind), offered = true)
            }
            is Incoming.Ack -> synchronized(held) {
                val get = SettingKind.forSet(event.type, event.subtype)
                if (get != null) {
                    val no = event.status != null && event.status != 0
                    if (no) LogBook.w("Band refused ${get.name.lowercase()} (status ${event.status})")
                    val flying = unanswered[get].orEmpty()
                    val write = pending[get]
                    // One that comes late is about the last write.
                    (if (flying.isEmpty()) write?.rhythm else flying.first())?.toString()?.let { choice ->
                        if (no) memory?.turnedDown(IRREGULAR_RHYTHM, choice) else memory?.taken(IRREGULAR_RHYTHM, choice)
                    }
                    // One more change is on its way, and it has the earlier ones in it: its answer counts for all.
                    if (flying.size > 1) {
                        unanswered[get] = flying.drop(1)
                        return
                    }
                    unanswered -= get
                    write?.answered = true
                    if (no) {
                        if (write != null && pending.remove(get, write)) {
                            write.timer?.cancel()
                            write.before?.let { old ->
                                _values.update { it + (get to old) }
                                if (event.status == Incoming.NOT_TAKEN) putBack(get, old)
                            }
                            memory?.ended(BandSupport.setting(get), SettingOutcome.REFUSED)
                        }
                    }
                    // Read back what the band actually kept.
                    refresh(get)
                    return
                }
                SettingKind.forGet(event.type, event.subtype)?.let { kind ->
                    if (event.status == 1) {
                        waiting.remove(kind)?.cancel()
                        refused.update { it + kind }
                        support.record(BandSupport.setting(kind), offered = false)
                    }
                }
            }
            else -> Unit
        }
    }

    companion object {
        /** Parts of a shared message that are proven to work on their own. */
        const val IRREGULAR_RHYTHM = "part_irregular_rhythm"
        const val SPO2_FREQUENCY = "part_spo2_frequency"
        const val STANDING_PAUSE = "part_standing_pause"

        /** What a Band 10 takes, and never says that it did (docs/protocol/spec-band-settings-extra.md §7). */
        private val WITHOUT_A_WORD = setOf(SettingKind.GOALS_SHOWN)

        private const val READ_TIMEOUT_MS = 5_000L
        private const val READ_SPACING_MS = 400L
        private const val ASK_GAP_MS = 2_000L

        /** The band answers in about half a second. */
        private const val ASK_FIRST_MS = 1_000L

        /** Nobody changes something on the wrist and then something here in less than this. */
        private const val FRESH_MS = 1_000L
        private const val MAX_ATTEMPTS = 2
        private const val PROBE_SPACING_MS = 12_000L
    }

    fun report(): List<String> = listOfNotNull(
        "Settings read: ${_values.value.keys.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "refused: ${refused.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "no answer: ${silent.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "hidden: ${unsupported.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
        rhythm?.let { on ->
            val outcome = memory?.records?.value?.deliveries?.get(IRREGULAR_RHYTHM)?.outcome
            "Irregular rhythm check, which the band never tells: ${if (on) "on" else "off"}, last one sent ${outcome?.name?.lowercase()}"
        },
    )
}
