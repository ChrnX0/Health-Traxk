package club.touchtech.openmemeband.ui.overview

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.ui.components.ScreenClock
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlin.math.roundToInt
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
    /** With the nights that say what is usual, for the words of an alert, and with who the user is. */
    internal data class State(val overview: Overview, val history: NightHistory, val profile: UserProfile? = null, val month: List<MonthDay> = emptyList()) {
        /** How the last VO₂ max stands among people of the user's sex and of the age that they had on its day. */
        val vo2: Vo2Rating? = profile?.let { user ->
            overview.areas.flatMap { it.numbers }.firstOrNull { it.kind == HealthNumbers.VO2 }?.newest?.let {
                Training.vo2Rating(it.value.roundToInt(), Period.between(user.birthday, LocalDate.ofEpochDay(it.day)).years, user.sex)
            }
        }
    }

    private val hub = application.features
    private val store = hub.health.store

    private val person = hub.store.state.map { it.weights.now to it.profile?.maxHeartRate }.distinctUntilChanged()

    private val facts: Flow<HealthFacts> = combine(store.changes, store.copied, OverviewChanges.flow, person, PhoneDay.current) { _, _, _, person, _ -> person }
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

    private val profile = hub.store.state.map { it.profile }.distinctUntilChanged()

    /** Null until it has been read once. */
    internal val state: StateFlow<State?> = combine(facts, hours, profile) { facts, now, profile -> State(facts.overview(now), facts.history, profile, facts.month) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private companion object {
        const val BETWEEN_MS = 2_000L
        const val LOOK_AGAIN_MS = 600_000L
    }
}
