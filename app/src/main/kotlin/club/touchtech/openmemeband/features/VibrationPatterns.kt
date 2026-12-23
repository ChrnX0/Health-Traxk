package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.StoredVibration
import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The rhythms the app comes with. [bandName] is how one is found again in the band's list, so it must not change. */
enum class VibrationPreset(val bandName: String, durationsMs: List<Int>) {
    SHORT("HT Short", listOf(150)),
    DOUBLE("HT Double", listOf(200, 150, 200)),
    TRIPLE("HT Triple", listOf(150, 120, 150, 120, 150)),
    LONG("HT Long", listOf(900)),
    HEARTBEAT("HT Heartbeat", listOf(120, 100, 250, 500, 120, 100, 250)),
    ;

    val rhythm: List<VibrationSegment> = Vibration.alternating(durationsMs)

    companion object {
        /** The one the band lists as [name]. How long a name it keeps isn't known, so the start is enough: the five differ by then. */
        fun of(name: String): VibrationPreset? = entries.firstOrNull { it.bandName == name || name.length >= DIFFER_BY && it.bandName.startsWith(name) }

        private const val DIFFER_BY = 4
    }
}

/** Where the vibration screen stands. */
enum class VibrationStatus { IDLE, READING, SAVING, NO_ANSWER, REFUSED, FULL, NOT_SAVED }

/** A vibration that left the band and the alerts it was used for. Without its [rhythm] it can't come back. */
data class DeletedVibration(val name: String, val rhythm: List<VibrationSegment>?, val events: List<Int>)

/**
 * The vibrations the band keeps and which one it uses for each kind of alert (call, notification, alarm…).
 * Read when the screen opens; nothing is written until the user asks for it. Every change starts from the list
 * the band has at that moment, goes one step at a time, and is only done once the list read back shows it.
 * See docs/protocol/spec-vibration.md.
 */
class VibrationPatterns(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    /** Told how each change ended. */
    private val onEnd: (ListEdit, SettingOutcome) -> Unit = { _, _ -> },
) {
    private val _settings = MutableStateFlow<VibrationSettings?>(null)
    val settings: StateFlow<VibrationSettings?> = _settings.asStateFlow()

    private val _status = MutableStateFlow(VibrationStatus.IDLE)
    val status: StateFlow<VibrationStatus> = _status.asStateFlow()

    private val _rhythms = MutableStateFlow<Map<String, List<VibrationSegment>>>(emptyMap())

    /** The rhythms made here, by name. The band never sends one back: this is the phone's copy. */
    val rhythms: StateFlow<Map<String, List<VibrationSegment>>> = _rhythms.asStateFlow()

    private val _deleted = MutableSharedFlow<DeletedVibration>(extraBufferCapacity = 4)

    /** Emits each vibration once it has left the band, for an Undo. */
    val deleted: SharedFlow<DeletedVibration> = _deleted.asSharedFlow()

    /** Every full list the band sends, for whoever is waiting for one; null when it refuses to send it. */
    private val lists = MutableSharedFlow<VibrationSettings?>(extraBufferCapacity = 4)

    /** Why the change being saved can't go on, when it is known. */
    @Volatile private var refusal: VibrationStatus? = null
    private var reading: Job? = null
    private var saving: Job? = null

    init {
        scope.launch { RhythmLibrary.changes.collect { _rhythms.value = RhythmLibrary.all(context) } }
    }

    fun refresh() {
        if (reading?.isActive == true || saving?.isActive == true || !connection.isReady) return
        reading = scope.launch {
            _status.value = VibrationStatus.READING
            refusal = null
            _status.value = if (read() != null) VibrationStatus.IDLE else refusal ?: VibrationStatus.NO_ANSWER
        }
    }

    /** Plays [rhythm] on the band once; nothing is stored. */
    fun play(rhythm: List<VibrationSegment>, quiet: Boolean = false): Boolean = connection.send(Vibration.play(rhythm), "play vibration", quiet)

    fun stop(): Boolean = connection.send(Vibration.stop(), "stop vibration")

    /** Uses [preset] for [eventType], storing it on the band first if it isn't there yet. */
    fun choose(eventType: Int, preset: VibrationPreset): Deferred<VibrationStatus>? = change(ListEdit.SAVE) { now ->
        val pattern = now.patterns.firstOrNull { VibrationPreset.of(it.name) == preset } ?: store(now, preset.bandName, preset.rhythm, eventType)
        pattern != null && use(eventType, pattern.id)
    }

    /** Uses the rhythm made here as [name] for [eventType]. A band that never had it gets it first. */
    fun choose(eventType: Int, name: String): Deferred<VibrationStatus>? = change(ListEdit.SAVE) { now ->
        val pattern = now.patterns.firstOrNull { it.name == name } ?: rhythms.value[name]?.let { store(now, name, it, eventType) }
        pattern != null && use(eventType, pattern.id)
    }

    /** Uses a pattern already on the band, or its default (0). */
    fun chooseStored(eventType: Int, patternId: Int): Deferred<VibrationStatus>? = change(ListEdit.SAVE) { use(eventType, patternId) }

    /** Stores [rhythm] as [name], and uses it for [eventType] when there is one. */
    fun create(name: String, rhythm: List<VibrationSegment>, eventType: Int?): Deferred<VibrationStatus>? = change(ListEdit.SAVE) { now ->
        val pattern = store(now, name.trim(), rhythm, eventType ?: NOTIFICATION)
        pattern != null && (eventType == null || use(eventType, pattern.id))
    }

    fun rename(id: Int, name: String): Deferred<VibrationStatus>? = change(ListEdit.SAVE) { now ->
        val old = now.own(id)?.name ?: return@change false
        connection.send(Vibration.rename(id, name.trim()), "rename vibration $id")
        delay(SETTLE_MS)
        val new = read()?.own(id)?.name
        (new != null && new != old).also { if (it) RhythmLibrary.rename(context, old, new!!) }
    }

    /** Deletes the stored pattern [id]. The alerts that use it go back to the default first. */
    fun delete(id: Int): Deferred<VibrationStatus>? = change(ListEdit.DELETE) { now ->
        val pattern = now.own(id) ?: return@change false
        val events = now.assignments.filter { it.patternId == id }.map { it.eventType }
        if (!events.all { use(it, 0) }) return@change false
        connection.send(Vibration.delete(id), "delete vibration $id")
        delay(SETTLE_MS)
        if (read()?.patterns?.none { it.id == id } != true) return@change false
        val preset = VibrationPreset.of(pattern.name)
        _deleted.tryEmit(DeletedVibration(preset?.bandName ?: pattern.name, preset?.rhythm ?: rhythms.value[pattern.name], events))
        if (preset == null) RhythmLibrary.forget(context, pattern.name)
        true
    }

    /** Stores [deleted] again and gives it back to the alerts that used it. */
    fun restore(deleted: DeletedVibration): Deferred<VibrationStatus>? = change(ListEdit.RESTORE) { now ->
        val rhythm = deleted.rhythm ?: return@change false
        val pattern = store(now, deleted.name, rhythm, deleted.events.firstOrNull() ?: NOTIFICATION) ?: return@change false
        deleted.events.all { use(it, pattern.id) }
    }

    /** Drops a rhythm this band doesn't have from the phone. */
    fun forget(name: String) {
        scope.launch { RhythmLibrary.forget(context, name) }
    }

    /** Whether another vibration already goes by [name]: two alike couldn't be told apart. [except] is the one being renamed. */
    fun taken(name: String, except: String? = null): Boolean {
        val asked = name.trim()
        val used = settings.value?.patterns.orEmpty().map { it.name } + rhythms.value.keys - setOfNotNull(except)
        return VibrationPreset.of(asked) != null || used.any { it.trim().equals(asked, ignoreCase = true) }
    }

    /**
     * Runs [work] on the list the band has now; it says whether the band ended up as asked. Null when the band is out
     * of reach or another change is under way. The answer comes even if the band goes away halfway.
     */
    private fun change(edit: ListEdit, work: suspend (VibrationSettings) -> Boolean): Deferred<VibrationStatus>? {
        if (!connection.isReady || saving?.isActive == true) return null
        val end = CompletableDeferred<VibrationStatus>()
        val before = reading
        saving = scope.launch {
            before?.join()
            _status.value = VibrationStatus.SAVING
            refusal = null
            answered = true
            val done = read()?.let { work(it) } == true
            val status = if (done) VibrationStatus.IDLE else refusal ?: if (answered) VibrationStatus.NOT_SAVED else VibrationStatus.NO_ANSWER
            _status.value = status
            onEnd(edit, outcome(status))
            end.complete(status)
        }.also { job -> job.invokeOnCompletion { if (end.complete(VibrationStatus.NO_ANSWER)) onEnd(edit, SettingOutcome.NO_REPLY) } }
        return end
    }

    private fun outcome(status: VibrationStatus) = when (status) {
        VibrationStatus.IDLE -> SettingOutcome.CONFIRMED
        VibrationStatus.REFUSED, VibrationStatus.FULL -> SettingOutcome.REFUSED
        VibrationStatus.NO_ANSWER -> SettingOutcome.NO_REPLY
        else -> SettingOutcome.KEPT_OTHER
    }

    /** Gives [eventType] the pattern [id], and says whether the band kept it. */
    private suspend fun use(eventType: Int, id: Int): Boolean {
        connection.send(Vibration.assign(eventType, id), "set vibration for event $eventType")
        delay(SETTLE_MS)
        val kept = read()?.assignments?.firstOrNull { it.eventType == eventType }?.patternId
        if (kept != id) LogBook.w("Vibration for event $eventType not kept (sent $id, band has ${kept ?: "no answer"})")
        return kept == id
    }

    /** Stores [rhythm] and gives back what the band lists for it; null when it isn't there. */
    private suspend fun store(now: VibrationSettings, name: String, rhythm: List<VibrationSegment>, eventType: Int): StoredVibration? {
        val id = Vibration.freeId(now)
        if (id == null) {
            refusal = VibrationStatus.FULL
            return null
        }
        connection.send(Vibration.create(id, name, rhythm, eventType), "store vibration $id")
        delay(SETTLE_MS)
        val kept = read()?.own(id) ?: return null
        if (kept.name != name) LogBook.w("The band kept ${kept.name.length} of the ${name.length} letters of a vibration's name")
        if (VibrationPreset.of(kept.name) == null) RhythmLibrary.keep(context, kept.name, rhythm)
        return kept
    }

    /** The pattern [id] when it is one that can be changed; the band's own can't. */
    private fun VibrationSettings.own(id: Int) = patterns.firstOrNull { it.id == id && !it.builtIn }

    /** The last time the band was asked for the list, it sent it. */
    @Volatile private var answered = true

    private suspend fun read(): VibrationSettings? {
        val list = withTimeoutOrNull(READ_TIMEOUT_MS) {
            lists.onSubscription { connection.send(Vibration.request(), "read vibrations") }.first()
        }
        answered = list != null
        return list
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.VibrationList -> {
                if (event.settings == null && (event.status ?: 0) != 0) {
                    LogBook.w("Band refused to send its vibrations (status ${event.status})")
                    refusal = VibrationStatus.REFUSED
                    lists.tryEmit(null)
                    return
                }
                // After a change the band may send a partial list, without the event types; skip it.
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
        reading?.cancel()
        saving?.cancel()
        _settings.value = null
        _status.value = VibrationStatus.IDLE
    }

    fun report(): List<String> {
        val s = _settings.value ?: return listOf("Vibrations: not read; made here ${rhythms.value.size}")
        return listOf(
            "Vibrations: ${s.assignments.joinToString { "${it.eventType}=${it.patternId}" }}; stored ${s.customIds.size} of ${s.maxPatterns ?: "?"}; " +
                "made here ${rhythms.value.size}; version ${s.version ?: "?"}; status ${_status.value.name.lowercase()}",
        )
    }

    private companion object {
        const val READ_TIMEOUT_MS = 5_000L
        const val SETTLE_MS = 600L

        /** The kind of alert a rhythm is stored under when none was named: app notifications. Any alert can use it all the same. */
        const val NOTIFICATION = 4
    }
}
