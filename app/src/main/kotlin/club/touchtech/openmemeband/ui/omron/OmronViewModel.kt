package club.touchtech.openmemeband.ui.omron

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.omron.proof
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The person's own scale and blood pressure monitor, and what came from them. */
class OmronViewModel(application: Application) : BandScreenViewModel(application) {
    /** The devices that a measurement ever came from. Until then nothing has shown that one is read right, and it is in testing. */
    internal val proven: StateFlow<Set<OmronModel>> = hub.settingMemory.records.map { proven(it.proven) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, proven(hub.settingMemory.records.value.proven))

    private fun proven(keys: Set<String>) = OmronModel.entries.filter { it.proof in keys }.toSet()
}
