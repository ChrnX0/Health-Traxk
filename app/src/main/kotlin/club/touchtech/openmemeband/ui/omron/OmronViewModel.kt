package club.touchtech.openmemeband.ui.omron

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.OwnReading
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.deleteOmron
import club.touchtech.openmemeband.health.kinds
import club.touchtech.openmemeband.health.newestFrom
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.proof
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Omron's own app, as Android and Health Connect call it. */
private const val OMRON_CONNECT = "jp.co.omron.healthcare.omron_connect"

/** The person's own scale and blood pressure monitor, and what came from them. */
class OmronViewModel(application: Application) : BandScreenViewModel(application) {
    private val store = hub.health.store

    internal fun reader(model: OmronModel): OmronReader = hub.health.omron.getValue(model)

    /** The devices that a measurement ever came from. Until then nothing has shown that one is read right, and it is in testing. */
    internal val proven: StateFlow<Set<OmronModel>> = hub.settingMemory.records.map { proven(it.proven) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, proven(hub.settingMemory.records.value.proven))

    private fun proven(keys: Set<String>) = OmronModel.entries.filter { it.proof in keys }.toSet()

    private val readings: Map<OmronModel, StateFlow<List<OwnReading<OmronReading>>?>> = OmronModel.entries.associateWith { model ->
        store.changes
            .map { if (model == OmronModel.SCALE) store.bodyReadings(0, Long.MAX_VALUE) else store.pressureReadings(0, Long.MAX_VALUE) }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** All that one of them measured, newest first. Null until it was read. */
    internal fun readings(model: OmronModel): StateFlow<List<OwnReading<OmronReading>>?> = readings.getValue(model)

    private val byOmronConnect: Map<OmronModel, StateFlow<Long?>> = OmronModel.entries.associateWith { model ->
        hub.health.others.state.map { it.version }.distinctUntilChanged()
            .map { store.newestFrom(OMRON_CONNECT, model.kinds) }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** When the official app last wrote to Health Connect something that one of them measures, Unix seconds. Null when nothing of it is here. */
    internal fun byOmronConnect(model: OmronModel): StateFlow<Long?> = byOmronConnect.getValue(model)

    internal fun forget(model: OmronModel) {
        viewModelScope.launch { reader(model).forget() }
    }

    internal fun delete(model: OmronModel, id: Long) {
        viewModelScope.launch {
            val said = try {
                withContext(Dispatchers.IO) { store.deleteOmron(model, id) }
                R.string.omron_deleted
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Omron: a measurement wasn't deleted (${e.javaClass.simpleName})")
                R.string.omron_not_deleted
            }
            say(said)
        }
    }
}
