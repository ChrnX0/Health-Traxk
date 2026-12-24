package club.touchtech.openmemeband.health

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.KeptRecording.Step
import club.touchtech.openmemeband.protocol.activity.NightRecording
import club.touchtech.openmemeband.protocol.activity.RecordingHead
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import club.touchtech.openmemeband.protocol.activity.StudySync
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Brings the night recordings from the band, at the end of a sync (docs/protocol/spec-night-recording.md §3): lists the ones it has, asks for
 * one at a time, and says that it is stored only once it is, because the band deletes its own on hearing so.
 */
class RecordingSyncer(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val bandNumber: (address: String) -> Int,
    /** Whether the person deleted the sleep that a recording is of ([HealthStore.isSleepDeleted]). */
    private val isSleepDeleted: (RecordingHead) -> Boolean,
    /** Unix seconds. */
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    /** Why the last sync may have left recordings on the band. */
    enum class Problem { NO_ANSWER, NO_SPACE }

    /** [receiving] is the one coming now, with [percent] of it here already. */
    data class State(val receiving: StudyFileId? = null, val percent: Int = 0, val problem: Problem? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val prefs = context.getSharedPreferences("night_recordings", Context.MODE_PRIVATE)
    private val inbox = Channel<Any>(Channel.UNLIMITED)

    @Volatile
    private var running = false

    /** The address of the band that says its switch is on. */
    @Volatile
    private var switchedOn: String? = null

    /** Told which band a night that the app read right came from. Given by the feature hub, which remembers what each band has shown to work. */
    var onRead: (address: String) -> Unit = {}

    // Counters for the diagnostics report.
    private var stored = 0
    private var bad = 0
    private var timedOut = 0

    fun start() {
        scope.launch { connection.studies.collect { if (running) inbox.trySend(it) } }
    }

    /** Called from the feature hub for 8/71 and 8/72 replies. */
    fun onBand(event: Incoming.StudyFileIds) {
        if (running) inbox.trySend(event) else LogBook.i("Recording: unrequested list (${event.ids?.size} files)")
    }

    /** What the band says of its switch, each time it does. */
    fun onSwitch(on: Boolean) {
        switchedOn = connection.readyAddress?.takeIf { on }
        switchedOn?.let(::expect)
    }

    /** The band at [address] may have a recording. A band nobody told to record is never asked for one. */
    private fun expect(address: String) = prefs.edit { putLong(until(address), clock() + EXPECTED_FOR) }

    private fun until(address: String) = "until:$address"

    /**
     * Brings what the band at [address] has and the phone doesn't, last night first. Between one and the next it stops when [giveWay] says that
     * someone waits for the link. [progress] hears how many are here of those that are to come, when there are any.
     */
    suspend fun run(address: String, giveWay: () -> Boolean = { false }, progress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        if (switchedOn == address) expect(address)
        val expected = prefs.getLong(until(address), 0L)
        if (expected == 0L) return
        while (inbox.tryReceive().isSuccess) Unit
        running = true
        var problem: Problem? = null
        try {
            val listed = linkedSetOf<StudyFileId>()
            var answered = true
            for (today in listOf(true, false)) {
                val list = list(today)
                if (list == null) {
                    answered = false
                    LogBook.w("Recording: no ${if (today) "today" else "earlier"} list from the band")
                    if (connection.readyAddress == address) problem = Problem.NO_ANSWER
                    break
                }
                LogBook.i("Recording: ${if (today) "today" else "earlier"} list: ${list.size} files ${list.joinToString { "type ${it.type} part ${it.part} v${it.version}" }}")
                listed += list.filter { it.isNightRecording }
            }
            if (listed.isEmpty()) {
                // Only once it says so: a band that was out of reach all that time may still have some.
                if (answered && clock() >= expected) prefs.edit { remove(until(address)) }
                return
            }
            expect(address)
            val band = bandNumber(address)
            val wanted = listed.sortedByDescending { it.timestamp }.filter { id ->
                val step = if (RecordingStore.isDeleted(context, id, band)) Step.CONFIRM else RecordingStore.kept(context, id.key(band))?.next(clock()) ?: Step.FETCH
                if (step == Step.CONFIRM) confirm(id)
                step == Step.FETCH
            }
            if (wanted.isNotEmpty()) progress(0, wanted.size)
            for ((i, id) in wanted.withIndex()) {
                if (giveWay()) break
                _state.value = State(receiving = id)
                fetch(id, address, band)
                progress(i + 1, wanted.size)
            }
        } catch (e: IOException) {
            LogBook.w("Recording: couldn't be stored, so the band keeps it", e)
            problem = Problem.NO_SPACE
        } finally {
            running = false
            _state.value = State(problem = problem)
        }
    }

    /** One of the band's two lists, which comes [StudySync.IDS_A_MESSAGE] at a time without a sign of being over. Null when it didn't come. */
    private suspend fun list(today: Boolean): List<StudyFileId>? {
        if (!connection.send(if (today) StudySync.todayIds() else StudySync.pastIds(), if (today) "today's recordings" else "earlier recordings")) return null
        val all = mutableListOf<StudyFileId>()
        var wait = LIST_TIMEOUT_MS
        while (true) {
            val message = withTimeoutOrNull(wait) {
                var reply: Incoming.StudyFileIds? = null
                while (reply == null) reply = (inbox.receive() as? Incoming.StudyFileIds)?.takeIf { it.today == today }
                reply
            } ?: return all.takeIf { it.isNotEmpty() }
            all += message.ids ?: return null
            if (message.ids.orEmpty().size < StudySync.IDS_A_MESSAGE) return all
            wait = MORE_TIMEOUT_MS
        }
    }

    private suspend fun fetch(id: StudyFileId, address: String, band: Int) {
        if (!connection.send(StudySync.request(id), "request night recording")) return
        while (true) {
            when (val e = withTimeoutOrNull(FILE_TIMEOUT_MS) { inbox.receive() }) {
                null -> {
                    timedOut++
                    return LogBook.w("Recording: timed out")
                }
                is BandEvent.StudyChunk -> _state.update { it.copy(percent = e.index * 100 / e.total) }
                is BandEvent.StudyFileReceived -> {
                    keep(StudyFile(e.file.id, e.file.raw, band), address)
                    if (e.file.id == id) return
                    LogBook.w("Recording: got one that wasn't asked for; still waiting")
                }
                is BandEvent.StudyFileError -> {
                    bad++
                    return LogBook.w("Recording: dropped, ${e.reason}")
                }
            }
        }
    }

    private fun keep(file: StudyFile, address: String) {
        if (!file.id.isNightRecording) return LogBook.i("Recording: file of another study (type ${file.id.type} part ${file.id.part} v${file.id.version})")
        if (RecordingStore.isDeleted(context, file.id, file.band)) return confirm(file.id)
        if (RecordingStore.head(file)?.let(isSleepDeleted) == true) {
            LogBook.i("Recording: not stored, its sleep was deleted here")
            RecordingStore.refuse(context, file.id, file.band)
            return confirm(file.id)
        }
        val kept = RecordingStore.keep(context, file, clock())
        stored++
        val night = NightRecording.parse(file)
        val off = night?.againstHeartRate()?.sorted()?.let { it.getOrNull(it.size / 2) }
        LogBook.i(
            "Recording: stored, ${file.raw.size} bytes, ${night?.shape() ?: "cut before its head ended"}" +
                off?.let { ", beats %+.1f a minute from the band's own".format(Locale.ROOT, it) }.orEmpty(),
        )
        if (off != null && abs(off) <= TOO_FAR) onRead(address)
        if (kept.next(clock()) == Step.CONFIRM) confirm(file.id)
    }

    private fun confirm(id: StudyFileId) {
        connection.send(StudySync.ack(id), "night recording stored")
    }

    /** Enough to tell from a diagnostic whether the format is read right, and nothing of how the heart was. */
    private fun NightRecording.shape() = "${if (head.finished) "closed" else "open"}, ${if (whole) "whole" else "cut"}, $minutes minutes, " +
        (inSight()?.joinToString("/", "pulse in sight ", "%") ?: "no pulse")

    fun report(): List<String> {
        val here = RecordingStore.list(context)
        return listOf(
            "Night recordings: ${here.size} on the phone, ${here.sumOf { it.size } / 1024} KB; this run: $stored stored, $bad bad, $timedOut timed out" +
                (state.value.problem?.let { "; last problem ${it.name.lowercase()}" } ?: ""),
        )
    }

    companion object {
        /** Among [club.touchtech.openmemeband.features.SettingRecords.proven]: the band recorded a night, and the app read it right. */
        const val PROOF = "night_recorded"

        /** Seconds. How long the band is still asked after its switch was last seen on, or after it last listed a recording. Then once more. */
        private const val EXPECTED_FOR = 7 * 86_400L
        private const val LIST_TIMEOUT_MS = 20_000L
        private const val MORE_TIMEOUT_MS = 3_000L
        private const val FILE_TIMEOUT_MS = 20_000L

        /** Beats a minute. Further than this from the band's own heart rate, what was read as beats is something else. */
        private const val TOO_FAR = 10.0
    }
}
