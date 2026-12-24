package club.touchtech.openmemeband.ui.recordings

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.RecordingExport
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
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

/** The nights the band recorded: which are on the phone, the one coming now, and taking them out of the app. */
class NightRecordingsViewModel(application: Application) : BandScreenViewModel(application) {
    /** Newest first. Null until they were read. */
    val nights: StateFlow<List<KeptRecording>?> = RecordingStore.changes
        .map { RecordingStore.list(application) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The night that is coming, and why the last sync may have left one on the band. */
    val coming: StateFlow<RecordingSyncer.State> = hub.health.recordings.state

    private val _exporting = MutableStateFlow(false)

    /** A ZIP is being written: with years of nights it takes a while. */
    val exporting: StateFlow<Boolean> = _exporting.asStateFlow()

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
}
