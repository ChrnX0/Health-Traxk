package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the band had counted on [date] when it said so, in the minute that begins at [at] (seconds). */
data class Counted(val date: LocalDate, val at: Long, val stats: RealtimeStats)

/**
 * The band's count of today as it last said it, kept once the live stream stops.
 *
 * The stream runs only while a screen that shows it is open, and what is stored is as old as the last sync. Without
 * this, the same day had the live number on Hoje and an older, smaller one on the other screens, and on Hoje itself
 * once the link dropped.
 */
class TodayCounters internal constructor(updates: Flow<RealtimeStats>, scope: CoroutineScope, private val now: () -> ZonedDateTime = ZonedDateTime::now) {
    private val _state = MutableStateFlow<Counted?>(null)

    /** The last count, of whatever day it was: compare [Counted.date] before showing it. */
    val state: StateFlow<Counted?> = _state.asStateFlow()

    init {
        scope.launch { updates.collect(::heard) }
    }

    private fun heard(live: RealtimeStats) {
        val at = now()
        // The band's clock can be a little behind the phone's: just after midnight it may still give yesterday's total.
        if (at.toLocalTime() < NEW_DAY_SURE) return
        // A heart rate is only true at its moment; the counters hold until the band says otherwise.
        // By the minute, so that a count that stands still doesn't redraw the screens every second.
        _state.value = Counted(at.toLocalDate(), at.truncatedTo(ChronoUnit.MINUTES).toEpochSecond(), live.copy(heartRate = null))
    }

    private companion object {
        val NEW_DAY_SURE: LocalTime = LocalTime.of(0, 2)
    }
}
