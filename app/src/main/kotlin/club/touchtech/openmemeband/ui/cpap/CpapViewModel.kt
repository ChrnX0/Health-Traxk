package club.touchtech.openmemeband.ui.cpap

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.CpapWithSleep
import club.touchtech.openmemeband.health.MyAirEntry
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.PausePulse
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.pausePulses
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.health.cpapNight
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.health.cpapSettings
import club.touchtech.openmemeband.health.cpapAhead
import club.touchtech.openmemeband.health.cpapMinutes
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.health.deletedCpap
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The nights of the CPAP, and what they come from. */
class CpapViewModel(application: Application) : BandScreenViewModel(application) {
    private val cpap = hub.health.cpap
    private val store = hub.health.store

    internal val state: StateFlow<MyAirSyncer.State> = cpap.state

    /** The person's AirSense 11, which gives its nights by Bluetooth. */
    internal val machine: AirSenseReader get() = hub.health.airSense

    /** What has shown to work. Until the proof of a way that nights come by is among it, what comes by that way is in testing. */
    val proven: StateFlow<Set<String>> = hub.settingMemory.records.map { it.proven }
        .stateIn(viewModelScope, SharingStarted.Eagerly, hub.settingMemory.records.value.proven)

    /** Newest first. Null until they were read. */
    val nights: StateFlow<List<CpapSummary>?> = store.changes
        .map { store.cpapSummaries() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The evenings whose night the person deleted: nobody says of those that the CPAP wasn't used. */
    val deleted: StateFlow<Set<LocalDate>> = store.changes
        .map { store.deletedCpap() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Moves when a night comes or goes, of the CPAP or of the band; one that is open is read again when it does. */
    val changes: StateFlow<Long> get() = store.changes

    /** Moves when a night recording comes, grows or goes, which [changes] says nothing of. */
    val recorded: StateFlow<Long> get() = RecordingStore.changes

    /** The night that began on [evening], beside the band's sleep. Null when it isn't on the phone. */
    internal suspend fun night(evening: LocalDate, zone: ZoneId): CpapWithSleep? = withContext(Dispatchers.IO) { store.cpapNight(evening, zone) }

    /** The night of [both] by the minute, no further than the hours that its page draws. */
    internal suspend fun minutes(both: CpapWithSleep): List<CpapMinute> = withContext(Dispatchers.IO) {
        val span = both.hours ?: return@withContext emptyList()
        // A minute is told by when it began: the one that the mask went on in began before that.
        store.cpapMinutes(both.night.evening).filter { it.time + 60 > span.start && it.time < span.end }
    }

    /** The pulse around each pause of [both], out of the night recordings. */
    internal suspend fun pulses(both: CpapWithSleep): Map<BreathingEvent, PausePulse> = withContext(Dispatchers.IO) { pausePulses(getApplication(), both.night.events) }

    /** How the CPAP was set when the night of [both] ended. Null when it didn't say. */
    internal suspend fun settings(both: CpapWithSleep): AirSenseSettings? = withContext(Dispatchers.IO) {
        // The settings are told by the CPAP's clock, and the night's end by the phone's.
        both.night.ended?.let { AirSenseSettings.inForce(store.cpapSettings(), it + store.cpapAhead(both.night.evening)) }
    }

    internal suspend fun signIn(email: String, password: String): MyAirEntry = cpap.signIn(email, password)

    internal suspend fun signInAgain(): MyAirEntry = cpap.signInAgain()

    internal suspend fun another(code: MyAirEntry.Code): MyAirEntry = cpap.another(code)

    internal suspend fun confirm(code: MyAirEntry.Code, typed: String): MyAirEntry = cpap.confirm(code, typed)

    /** Reads what is new by each way that may answer. The machine is looked for even if nobody can be asked for the account, and the other way round. */
    fun readNow() {
        if (machine.state.value.readable) machine.readNow()
        cpap.readNow()
    }

    fun forgetMachine() {
        viewModelScope.launch { machine.forget() }
    }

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
