package club.touchtech.openmemeband.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ActiveCalc
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.activity.ActiveWeek
import club.touchtech.openmemeband.ui.health.DayCache
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A week of active minutes, with the ones before it to hold it against. */
internal data class ActivePage(
    /** Oldest first; the last one is the week asked for. */
    val weeks: List<ActiveWeek>,
    /** What was recorded in that week, by when it started. */
    val workouts: Map<Long, HealthStore.Workout>,
) {
    val week: ActiveWeek get() = weeks.last()
    val usual: ActiveWeek.Usual? get() = ActiveWeek.usual(weeks.dropLast(1))
}

/** Everything is asked for by the week's first day. */
internal class ActiveViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store
    private val version = MutableStateFlow(0L)
    private val pages = DayCache(version, ::loadPage)

    /** Apart from [pages]: the tile on Hoje needs one week and shouldn't wait for the others. */
    private val singles = DayCache(version) { first -> load(first, 1).single() }

    init {
        viewModelScope.launch {
            merge(
                store.changes.drop(1), StrengthLogStore.changes.drop(1),
                // Where the band sent no intensity, it is worked out from the highest heart rate.
                hub.state.map { it.profile?.maxHeartRate }.distinctUntilChanged().drop(1),
            ).collect { version.update { it + 1 } }
        }
    }

    fun page(first: LocalDate): Flow<ActivePage> = pages.flow(first)

    fun cached(first: LocalDate): ActivePage? = pages.cached(first)

    fun week(first: LocalDate): Flow<ActiveWeek> = singles.flow(first)

    fun cachedWeek(first: LocalDate): ActiveWeek? = singles.cached(first)

    /** Reads the week for a page that is about to show it, unless it is known already. */
    suspend fun knowWeek(first: LocalDate) = singles.know(first)

    private fun load(last: LocalDate, count: Int): List<ActiveWeek> = ActiveCalc.weeks(
        store, last.minusWeeks(count - 1L), count, ZoneId.systemDefault(), hub.state.value.profile?.maxHeartRate,
        StrengthLogStore.sessions(getApplication()), System.currentTimeMillis() / 1000,
    )

    private fun loadPage(first: LocalDate): ActivePage {
        fun start(day: LocalDate) = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        return ActivePage(load(first, WEEKS), store.workoutsIn(start(first), start(first.plusWeeks(1))).associateBy { it.start })
    }

    private companion object {
        /** About three months. */
        const val WEEKS = 13
    }
}
