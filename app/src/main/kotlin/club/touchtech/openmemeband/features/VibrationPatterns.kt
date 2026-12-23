package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.protocol.features.VibrationSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The patterns the app can store on the band. [bandName] is how one is found again in the band's
 * list, so it must not change. Durations are motor on, off, on… in milliseconds.
 */
enum class VibrationPreset(val bandName: String, val durationsMs: List<Int>) {
    SHORT("HT Short", listOf(150)),
    DOUBLE("HT Double", listOf(200, 150, 200)),
    TRIPLE("HT Triple", listOf(150, 120, 150, 120, 150)),
    LONG("HT Long", listOf(900)),
    HEARTBEAT("HT Heartbeat", listOf(120, 100, 250, 500, 120, 100, 250)),
}

/** Where the vibration screen stands. */
enum class VibrationStatus { IDLE, READING, SAVING, NO_ANSWER, REFUSED, FULL, NOT_SAVED }

/**
 * Which vibration the band uses for each kind of event (call, notification, alarm…). Read when the
 * screen opens; nothing is written until the user picks one. Picking a preset stores it on the band
 * the first time, then assigns it, and reads the list back to check. Patterns already on the band
 * are never renamed or deleted. See docs/protocol/spec-vibration.md.
 */
class VibrationPatterns(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    /** Told how each change ended. */
    private val onEnd: (SettingOutcome) -> Unit = {},
) {
    private val _settings = MutableStateFlow<VibrationSettings?>(null)
    val settings: StateFlow<VibrationSettings?> = _settings.asStateFlow()

    private val _status = MutableStateFlow(VibrationStatus.IDLE)
    val status: StateFlow<VibrationStatus> = _status.asStateFlow()

    /** Every full list the band sends, for whoever is waiting for one; null when it refuses to send it. */
    private val lists = MutableSharedFlow<VibrationSettings?>(extraBufferCapacity = 4)

    /** How the band turned down the change being saved, if it did. */
    @Volatile private var refusal: VibrationStatus? = null

    /** The band turned down the last request for the list. */
    @Volatile private var readRefused = false
    private var job: Job? = null

    fun refresh() {
        if (job?.isActive == true || !connection.isReady) return
        job = scope.launch {
            _status.value = VibrationStatus.READING
            _status.value = if (read() != null) VibrationStatus.IDLE else if (readRefused) VibrationStatus.REFUSED else VibrationStatus.NO_ANSWER
        }
    }

    /** Plays [preset] on the band once; nothing is stored. */
    fun test(preset: VibrationPreset): Boolean = connection.send(Vibration.play(preset.durationsMs), "test vibration")

    /** Plays [durationsMs] (motor on, off, on…) once, for the breathing guide; nothing is stored. */
    fun play(durationsMs: List<Int>): Boolean = connection.isReady && connection.send(Vibration.play(durationsMs), "breathing vibration", quiet = true)

    /** Uses [preset] for [eventType], storing it on the band first if it isn't there yet. */
    fun choose(eventType: Int, preset: VibrationPreset): Boolean = change(eventType) { now -> storedId(now, preset, eventType) }

    /** Uses a pattern already on the band, or its default (0). */
    fun chooseStored(eventType: Int, patternId: Int): Boolean = change(eventType) { patternId }

    private fun change(eventType: Int, patternId: suspend (VibrationSettings) -> Int?): Boolean {
        if (!connection.isReady) return false
        if (job?.isActive == true) return true // one change at a time; the screen shows it's busy
        job = scope.launch {
            _status.value = VibrationStatus.SAVING
            refusal = null
            // Start from what the band has now, not from an old copy.
            val now = read()
            val id = now?.let { patternId(it) }
            if (id == null) {
                if (_status.value == VibrationStatus.SAVING) _status.value = notSaved()
                ended()
                return@launch
            }
            connection.send(Vibration.assign(eventType, id), "set vibration for event $eventType")
            delay(SETTLE_MS)
            val kept = read()?.assignments?.firstOrNull { it.eventType == eventType }?.patternId
            if (kept != id) LogBook.w("Vibration for event $eventType not kept (sent $id, band has ${kept ?: "no answer"})")
            _status.value = if (kept == id) VibrationStatus.IDLE else notSaved()
            ended()
        }
        return true
    }

    private fun ended() = onEnd(
        when (_status.value) {
            VibrationStatus.IDLE -> SettingOutcome.CONFIRMED
            VibrationStatus.REFUSED, VibrationStatus.FULL -> SettingOutcome.REFUSED
            VibrationStatus.NO_ANSWER -> SettingOutcome.NO_REPLY
            else -> SettingOutcome.KEPT_OTHER
        },
    )

    private fun notSaved() = refusal ?: if (readRefused) VibrationStatus.REFUSED else VibrationStatus.NOT_SAVED

    /** The id of [preset] on the band; stores it if missing. Null when that didn't work. */
    private suspend fun storedId(now: VibrationSettings, preset: VibrationPreset, eventType: Int): Int? {
        now.patterns.firstOrNull { it.name == preset.bandName }?.let { return it.id }
        val id = Vibration.freeId(now)
        if (id == null) {
            _status.value = VibrationStatus.FULL
            return null
        }
        connection.send(Vibration.create(id, preset.bandName, preset.durationsMs, eventType), "store vibration ${preset.name.lowercase()}")
        delay(SETTLE_MS)
        // Only assign a pattern the band says it has.
        return read()?.patterns?.firstOrNull { it.name == preset.bandName }?.id
    }

    private suspend fun read(): VibrationSettings? = withTimeoutOrNull(READ_TIMEOUT_MS) {
        lists.onSubscription {
            readRefused = false
            connection.send(Vibration.request(), "read vibrations")
        }.first()
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.VibrationList -> {
                // After a change the band may send a partial list, without the event types; skip it.
                if (event.settings == null && (event.status ?: 0) != 0) {
                    LogBook.w("Band refused to send its vibrations (status ${event.status})")
                    readRefused = true
                    lists.tryEmit(null)
                    return
                }
                val list = event.settings?.takeIf { it.assignments.isNotEmpty() } ?: return
                _settings.value = list
                lists.tryEmit(list)
            }
            is Incoming.VibrationChanged ->
                if ((event.status ?: 0) != 0 || (event.ack ?: 0) != 0) {
                    refusal = if (event.ack == 1) VibrationStatus.FULL else VibrationStatus.REFUSED
                    LogBook.w("Band refused vibration change 2/${event.subtype} (status ${event.status}, ack ${event.ack})")
                }
            else -> Unit
        }
    }

    fun onDisconnected() {
        job?.cancel()
        _settings.value = null
        _status.value = VibrationStatus.IDLE
    }

    fun report(): List<String> {
        val s = _settings.value ?: return listOf("Vibrations: not read")
        return listOf(
            "Vibrations: ${s.assignments.joinToString { "${it.eventType}=${it.patternId}" }}; stored ${s.customIds.size} of ${s.maxPatterns ?: "?"}; status ${_status.value.name.lowercase()}",
        )
    }

    private companion object {
        const val READ_TIMEOUT_MS = 5_000L
        const val SETTLE_MS = 600L
    }
}
