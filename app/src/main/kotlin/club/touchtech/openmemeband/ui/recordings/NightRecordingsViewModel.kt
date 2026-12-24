package club.touchtech.openmemeband.ui.recordings

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.RecordingExport
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.NightRecording
import club.touchtech.openmemeband.protocol.activity.followedSeconds
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One night as the band recorded it. */
class RecordedNight(
    val kept: KeptRecording,
    /** How long the recording is. */
    val minutes: Int,
    /** For how much of that time, in percent, the green, the red and the infrared light had the pulse. Null when none of them ever did. */
    val lights: List<Int>?,
    /** False when the file stops midway, or has parts that can't be read. */
    val whole: Boolean,
    /** The day that has this night on the sleep page. Null when the band sent no sleep for it. */
    val sleepDay: LocalDate?,
)

/** The nights the band recorded: which are on the phone, the one coming now, taking them out of the app and deleting them. */
class NightRecordingsViewModel(application: Application) : BandScreenViewModel(application) {
    /** Newest first. Null until they were read. */
    val nights: StateFlow<List<KeptRecording>?> = RecordingStore.changes
        .map { RecordingStore.list(application) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The night that is coming, and why the last sync may have left one on the band. */
    val coming: StateFlow<RecordingSyncer.State> = hub.health.recordings.state

    /** Whether a night from this band was ever read here. Until then all of this is from the band's program, and in testing. */
    val proven: StateFlow<Boolean> = hub.settingMemory.records.map { RecordingSyncer.PROOF in it.proven }
        .stateIn(viewModelScope, SharingStarted.Eagerly, RecordingSyncer.PROOF in hub.settingMemory.records.value.proven)

    private val _exporting = MutableStateFlow(false)

    /** A ZIP is being written: with years of nights it takes a while. */
    val exporting: StateFlow<Boolean> = _exporting.asStateFlow()

    /** Move when what [night] says of one may be another by now. */
    val recordingChanges: StateFlow<Long> = RecordingStore.changes
    val sleepChanges: StateFlow<Long> = hub.health.store.changes

    /** Reads the night [key]. Null when it isn't on the phone. */
    suspend fun night(key: String): RecordedNight? = withContext(Dispatchers.IO) {
        val kept = RecordingStore.kept(getApplication(), key) ?: return@withContext null
        val read = RecordingStore.read(getApplication(), key)
        val seconds = (read?.readings ?: 0) / NightRecording.READINGS_A_SECOND
        val beats = read?.run { listOf(green, red, infrared) }.orEmpty()
        RecordedNight(
            kept,
            minutes = seconds / 60,
            lights = beats.map { (it.followedSeconds() * 100L / maxOf(seconds, 1)).toInt().coerceAtMost(100) }.takeIf { beats.any { it.isNotEmpty() } },
            whole = read?.whole == true,
            sleepDay = sleepDay(kept.began, maxOf(kept.head?.awake ?: 0, kept.began + seconds)),
        )
    }

    private fun sleepDay(from: Long, to: Long): LocalDate? =
        hub.health.store.sleeps(from - DAY_S, to + DAY_S).byDay(ZoneId.systemDefault())
            .firstOrNull { day -> (day.extras + day.main).any { it.end > from && it.start < to } }?.date

    /** Deletes [night] here, and on the band if it still has it. */
    fun delete(night: KeptRecording) {
        viewModelScope.launch {
            val gone = withContext(Dispatchers.IO) { RecordingStore.delete(getApplication(), listOf(night.key)) }
            say(if (gone > 0) R.string.rec_deleted else R.string.rec_delete_failed)
        }
    }

    fun syncNow() = hub.health.syncer.sync(background = false)

    fun export(nights: List<KeptRecording>) {
        if (_exporting.value) return
        _exporting.value = true
        viewModelScope.launch {
            try {
                RecordingExport.share(getApplication(), nights)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Recording export failed", e)
                say(R.string.traxk_export_failed)
            } finally {
                _exporting.value = false
            }
        }
    }

    private companion object {
        const val DAY_S = 86_400L
    }
}
