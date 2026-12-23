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

/** A pulse and when it was heard, in seconds since 1970. */
data class Heard(val bpm: Int, val at: Long)

/** The pulses the band said on one day. The [last] one's time is that of its minute. */
data class Pulses(val lowest: Heard, val highest: Heard, val last: Heard) {
    /** Of two equal ones, the first was the lowest or the highest. */
    fun and(next: Heard) = Pulses(
        lowest = if (next.bpm < lowest.bpm) next else lowest,
        highest = if (next.bpm > highest.bpm) next else highest,
        last = next.copy(at = next.at - next.at % 60),
    )
}

/** What the band had counted on [date] when it said so, in the minute that begins at [at] (seconds), and the pulses it said that day. */
data class Counted(val date: LocalDate, val at: Long, val stats: RealtimeStats, val pulses: Pulses? = null) {
    /** The day's lowest pulse, given the lowest one [stored]: that one is as old as the last sync. */
    fun low(stored: Int?): Int? = listOfNotNull(stored, pulses?.lowest?.bpm).minOrNull()

    /** The day's highest pulse, given the highest one [stored]. */
    fun high(stored: Int?): Int? = listOfNotNull(stored, pulses?.highest?.bpm).maxOrNull()
}

/**
 * The band's count of today as it last said it, kept once the live stream stops.
 *
 * The stream runs only while a screen that shows it is open, and what is stored is as old as the last sync. Without
 * this, the same day had the live number on Hoje and an older, smaller one on the other screens, and on Hoje itself
 * once the link dropped. [pulses] are those of a workout's own messages, which bring no count of the day.
 */
class TodayCounters internal constructor(counts: Flow<RealtimeStats>, pulses: Flow<Int>, scope: CoroutineScope, private val now: () -> ZonedDateTime = ZonedDateTime::now) {
    private val _state = MutableStateFlow<Counted?>(null)

    /** The last count, of whatever day it was: compare [Counted.date] before showing it. */
    val state: StateFlow<Counted?> = _state.asStateFlow()

    init {
        scope.launch { counts.collect { heard(it, it.heartRate) } }
        scope.launch { pulses.collect { heard(null, it) } }
    }

    @Synchronized
    private fun heard(count: RealtimeStats?, bpm: Int?) {
        val at = now()
        // The band's clock can be a little behind the phone's: just after midnight it may still give yesterday's total.
        if (at.toLocalTime() < NEW_DAY_SURE) return
        val before = _state.value?.takeIf { it.date == at.toLocalDate() }
        val pulse = bpm?.takeIf { it > 0 }?.let { Heard(it, at.toEpochSecond()) }
        _state.value = Counted(
            date = at.toLocalDate(),
            // By the minute, so that a count that stands still doesn't redraw the screens every second.
            at = if (count == null && before != null) before.at else at.truncatedTo(ChronoUnit.MINUTES).toEpochSecond(),
            // A heart rate is only true at its moment, so it goes apart, with its time; the counters hold until the band says otherwise.
            stats = count?.copy(heartRate = null) ?: before?.stats ?: NOTHING,
            pulses = if (pulse == null) before?.pulses else (before?.pulses ?: Pulses(pulse, pulse, pulse)).and(pulse),
        )
    }

    private companion object {
        val NOTHING = RealtimeStats(null, null, null, null)
        val NEW_DAY_SURE: LocalTime = LocalTime.of(0, 2)
    }
}
