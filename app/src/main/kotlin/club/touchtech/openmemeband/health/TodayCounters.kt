package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import java.time.Duration
import java.time.LocalDate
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
    private val _state = MutableStateFlow<Map<LocalDate, Counted>>(emptyMap())

    /** Today's last count, and that of the day before: just after midnight a screen can still be on it. */
    val state: StateFlow<Map<LocalDate, Counted>> = _state.asStateFlow()

    /** The last day the band was seen to begin, by its count starting over. */
    private var begun: LocalDate? = null

    init {
        scope.launch { counts.collect { heard(it, it.heartRate) } }
        scope.launch { pulses.collect { heard(null, it) } }
    }

    @Synchronized
    private fun heard(said: RealtimeStats?, bpm: Int?) {
        val at = now()
        val today = at.toLocalDate()
        // A heart rate is only true at its moment, so it goes apart, with its time; the counters hold until the band says otherwise.
        val count = said?.takeIf { isOfToday(it, at) }?.copy(heartRate = null)
        val pulse = bpm?.takeIf { it > 0 }?.let { Heard(it, at.toEpochSecond()) }
        if (count == null && pulse == null) return
        val before = _state.value[today]
        val counted = Counted(
            date = today,
            // By the minute, so that a count that stands still doesn't redraw the screens every second.
            at = if (count == null && before != null) before.at else at.truncatedTo(ChronoUnit.MINUTES).toEpochSecond(),
            stats = count ?: before?.stats ?: NOTHING,
            pulses = if (pulse == null) before?.pulses else (before?.pulses ?: Pulses(pulse, pulse, pulse)).and(pulse),
        )
        _state.value = _state.value.filterKeys { it == today.minusDays(1) } + (today to counted)
    }

    /**
     * Whether [count], said at [at], is of the phone's day. A count comes with no date, and the band's clock can be some way
     * from the phone's: around midnight it is the count that tells, since a new day starts from nothing.
     */
    private fun isOfToday(count: RealtimeStats, at: ZonedDateTime): Boolean {
        val today = at.toLocalDate()
        val next = at.plus(APART).toLocalDate()
        // Another band's count says nothing about this one's.
        val last = listOf(today, today.minusDays(1)).firstNotNullOfOrNull { day -> _state.value[day]?.stats?.takeIf { it.band == count.band }?.steps }
        if (last != null && (count.steps ?: last) < last) begun = next
        return if (next != today) begun != next else begun == today || at.minus(APART).toLocalDate() == today
    }

    private companion object {
        val NOTHING = RealtimeStats(null, null, null, null)

        /** As far as the two clocks are expected to be from each other. */
        val APART: Duration = Duration.ofMinutes(2)
    }
}
