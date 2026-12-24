package club.touchtech.openmemeband.ui.cpap

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.MyAirEntry
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The myAir account and the nights of the CPAP that came from it. */
class CpapViewModel(application: Application) : BandScreenViewModel(application) {
    private val cpap = hub.health.cpap
    private val store = hub.health.store

    internal val state: StateFlow<MyAirSyncer.State> = cpap.state

    /** Whether a night of the CPAP ever went with one that the band recorded. Until then nothing has shown that it is read right, and it is in testing. */
    val proven: StateFlow<Boolean> = hub.settingMemory.records.map { MyAirSyncer.PROOF in it.proven }
        .stateIn(viewModelScope, SharingStarted.Eagerly, MyAirSyncer.PROOF in hub.settingMemory.records.value.proven)

    /** Newest first. Null until they were read. */
    val nights: StateFlow<List<CpapSummary>?> = store.changes
        .map { store.cpapSummaries() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    internal suspend fun signIn(email: String, password: String): MyAirEntry = cpap.signIn(email, password)

    internal suspend fun signInAgain(): MyAirEntry = cpap.signInAgain()

    internal suspend fun another(code: MyAirEntry.Code): MyAirEntry = cpap.another(code)

    internal suspend fun confirm(code: MyAirEntry.Code, typed: String): MyAirEntry = cpap.confirm(code, typed)

    fun readNow() = cpap.readNow()

    fun signOut() {
        viewModelScope.launch { cpap.signOut() }
    }

    fun eraseNights() {
        viewModelScope.launch {
            val said = try {
                cpap.eraseNights()
                R.string.cpap_erased
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("myAir: the nights weren't erased (${e.javaClass.simpleName})")
                R.string.cpap_erase_failed
            }
            say(said)
        }
    }
}
