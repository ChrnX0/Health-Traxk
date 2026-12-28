package club.touchtech.openmemeband.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.LightCalc
import club.touchtech.openmemeband.health.LightDay
import club.touchtech.openmemeband.health.LightRhythm
import club.touchtech.openmemeband.protocol.activity.LightMovement
import club.touchtech.openmemeband.ui.health.DayCache
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The light and the movement of each day, and of the two weeks up to it. */
internal class LightViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val days = DayCache(store.changes) { LightCalc.day(store, it, ZoneId.systemDefault(), now()) }

    /** Apart from [days]: these are fourteen times as many minutes, and a day shouldn't wait for them. */
    private val rhythms = DayCache(store.changes) { LightCalc.rhythm(store, it, ZoneId.systemDefault(), now()) }

    /** The last few periods looked at, by their first and last day, so that going back to one shows it at once. */
    private val periods = object : LinkedHashMap<Pair<LocalDate, LocalDate>, StateFlow<Map<LocalDate, LightMovement.Day>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<LocalDate, LocalDate>, StateFlow<Map<LocalDate, LightMovement.Day>>>?) = size > 12
    }

    fun day(date: LocalDate): Flow<LightDay> = days.flow(date)

    fun cachedDay(date: LocalDate): LightDay? = days.cached(date)

    /** Begins to read [date] before a page asks for it. */
    fun warm(date: LocalDate) {
        viewModelScope.launch { days.warm(date) }
    }

    fun weeks(last: LocalDate): Flow<LightRhythm> = rhythms.flow(last)

    fun cachedWeeks(last: LocalDate): LightRhythm? = rhythms.cached(last)

    /** The light of each day from [first] to [last] with any; none until they are read. */
    fun period(first: LocalDate, last: LocalDate): StateFlow<Map<LocalDate, LightMovement.Day>> = synchronized(periods) {
        periods.getOrPut(first to last) {
            store.changes.map { LightCalc.byDay(store, first, last, ZoneId.systemDefault(), now()) { it.light } }
                .flowOn(Dispatchers.IO)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
        }
    }

    private fun now() = System.currentTimeMillis() / 1000
}
