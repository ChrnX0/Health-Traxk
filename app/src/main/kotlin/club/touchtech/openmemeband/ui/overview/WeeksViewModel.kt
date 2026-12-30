package club.touchtech.openmemeband.ui.overview

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.overview.Weeks
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The last weeks of every number of this phone, side by side. */
class WeeksViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store

    private val maxHeartRate = hub.store.state.map { it.profile?.maxHeartRate }.distinctUntilChanged()

    /** Null until it has been worked out once. */
    internal val state: StateFlow<List<Weeks.Row>?> = combine(store.changes, store.copied, OverviewChanges.flow, maxHeartRate) { _, _, _, max -> max }
        .conflate()
        .map { read(getApplication(), store, it, ZoneId.systemDefault()) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun read(context: Context, store: HealthStore, maxHeartRate: Int?, zone: ZoneId): List<Weeks.Row> {
        val today = LocalDate.now(zone)
        return store.kept(listOf("weeks", today, zone, maxHeartRate, OverviewChanges.now)) {
            val facts = FactsReader(context, store, weight = null, maxHeartRate, today, zone, back = Weeks.DAYS).read()
            Weeks.of(facts.known, today.toEpochDay(), facts.history.unusual)
        }
    }
}
