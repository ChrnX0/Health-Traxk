package club.touchtech.openmemeband.ui.overview

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.ui.components.ScreenClock
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform

/** All that is known of the user's health, for the tab and the pages of its areas: worked out again when something that it rests on changes, on this phone. */
class OverviewViewModel(application: Application) : AndroidViewModel(application) {
    /** With the nights that say what is usual, for the words of an alert. */
    internal data class State(val overview: Overview, val history: NightHistory)

    private val hub = application.features
    private val store = hub.health.store

    private val person = hub.store.state.map { it.weights.now to it.profile?.maxHeartRate }.distinctUntilChanged()

    private val facts: Flow<HealthFacts> = combine(store.changes, OverviewChanges.flow(application), person, PhoneDay.current) { _, _, person, _ -> person }
        .conflate()
        .transform { (weight, maxHeartRate) ->
            val zone = ZoneId.systemDefault()
            emit(HealthFacts.read(getApplication(), store, weight, maxHeartRate, LocalDate.now(zone), zone))
            // The first answer comes at once. While the band sends its files one by one, each of them a change, the next ones wait a little.
            delay(BETWEEN_MS)
        }
        .flowOn(Dispatchers.IO)

    /** A fever of yesterday stops being news with no change of the data. */
    private val hours = flow {
        while (true) {
            emit(ScreenClock.millis() / 1000)
            delay(LOOK_AGAIN_MS)
        }
    }

    /** Null until it has been read once. */
    internal val state: StateFlow<State?> = combine(facts, hours) { facts, now -> State(facts.overview(now), facts.history) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private companion object {
        const val BETWEEN_MS = 2_000L
        const val LOOK_AGAIN_MS = 600_000L
    }
}
