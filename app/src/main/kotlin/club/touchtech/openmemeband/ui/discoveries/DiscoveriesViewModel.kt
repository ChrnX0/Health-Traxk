package club.touchtech.openmemeband.ui.discoveries

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.protocol.discovery.ChangeDay
import club.touchtech.openmemeband.protocol.discovery.DiscoveryReport
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.SelfTrial
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/** Runs the discoveries on this phone's own history. Nothing leaves the phone and nothing is written to the band. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveriesViewModel(application: Application) : AndroidViewModel(application) {
    /** [changes] comes after the rest, because it takes the longest; null while it is being worked out. */
    data class Findings(val history: NightHistory, val report: DiscoveryReport, val changes: ChangeDay.Result?)

    internal data class State(val findings: Findings, val saved: DiscoveryStore.Saved, val tonight: Long)

    private val store = application.features.health.store
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private val saved: Flow<DiscoveryStore.Saved> = DiscoveryStore.changes.map { DiscoveryStore.read(getApplication()) }.flowOn(Dispatchers.IO)

    /** The first day to read: a year back, or further when an old trial needs its nights for the result. */
    private val firstDay = combine(saved, PhoneDay.current) { s, _ -> s }
        .map { s -> minOf(yearAgo(), s.trials.minOfOrNull { t -> t.plan.nights.minOf { it.day } } ?: Long.MAX_VALUE) }
        .distinctUntilChanged()

    private val findings: Flow<Findings> = combine(firstDay, store.changes, SleepDiaryStore.changes, LifeModeStore.changes, PhoneDay.current) { first, _, _, _, _ ->
        DiscoveryHistory.read(getApplication(), store, LocalDate.ofEpochDay(first), LocalDate.now(zone), zone)
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)
        .transformLatest { all ->
            val year = all.since(yearAgo())
            val report = DiscoveryReport.of(year)
            emit(Findings(all, report, null))
            emit(Findings(all, report, ChangeDay.find(year.readings, year.markers)))
        }
        .flowOn(Dispatchers.Default)

    internal val state: StateFlow<State?> = combine(findings, saved, PhoneDay.current) { f, s, _ -> State(f, s, tonight()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun yearAgo(): Long = LocalDate.now(zone).minusDays(HISTORY_DAYS).toEpochDay()

    /** The day the coming night ends on. Before 5 a.m. that night is still the one of the day before. */
    private fun tonight(): Long = LocalDateTime.now(zone).minusHours(NIGHT_ENDS_HOUR).toLocalDate().toEpochDay() + 1

    fun answer(day: Long, hadReason: Boolean?) = write { DiscoveryStore.setReason(getApplication(), day, hadReason) }

    fun startTrial(factor: String, metric: NightMetric, blocks: Int, run: Int) = write {
        val plan = SelfTrial.plan(metric, tonight(), blocks, run, Random.nextLong())
        DiscoveryStore.save(getApplication(), DiscoveryStore.Trial(UUID.randomUUID().toString(), factor.trim(), plan))
    }

    internal fun setFollowed(trial: DiscoveryStore.Trial, day: Long, followed: Boolean) = write {
        DiscoveryStore.setFollowed(getApplication(), trial.id, day, followed)
    }

    fun deleteTrial(id: String) = write { DiscoveryStore.deleteTrial(getApplication(), id) }

    private fun write(change: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) { change() }
    }

    companion object {
        const val HISTORY_DAYS = 365L
        private const val NIGHT_ENDS_HOUR = 5L
    }
}
