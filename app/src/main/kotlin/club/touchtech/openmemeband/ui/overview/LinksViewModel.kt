package club.touchtech.openmemeband.ui.overview

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.discovery.DayLinks
import club.touchtech.openmemeband.protocol.overview.HealthLinks
import club.touchtech.openmemeband.protocol.overview.Known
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

/** What goes along with what in the last year of this phone. A year is read, so only while its page is open. */
class LinksViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store

    private val maxHeartRate = hub.store.state.map { it.profile?.maxHeartRate }.distinctUntilChanged()

    /** Null until it has been worked out once. */
    internal val state: StateFlow<List<DayLinks.Link>?> = combine(store.changes, store.copied, OverviewChanges.flow, maxHeartRate) { _, _, _, max -> max }
        .conflate()
        .map { readLinks(getApplication(), store, it, ZoneId.systemDefault()) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** Call off the main thread. */
internal fun readLinks(context: Context, store: HealthStore, maxHeartRate: Int?, zone: ZoneId): List<DayLinks.Link> {
    val today = LocalDate.now(zone)
    return store.kept(listOf("links", today, zone, maxHeartRate, OverviewChanges.now)) {
        // The same reader as the overview, a year back and only the groups that have a number of the pairs.
        val reader = FactsReader(context, store, weight = null, maxHeartRate, today, zone, back = DayLinks.DAYS)
        val known: List<Known> = (reader.nights() + reader.band() + reader.active() + reader.told()).filterNotNull()
        HealthLinks.of(known, today.toEpochDay(), reader.history.unusual, reader.history.calendar)
    }
}
