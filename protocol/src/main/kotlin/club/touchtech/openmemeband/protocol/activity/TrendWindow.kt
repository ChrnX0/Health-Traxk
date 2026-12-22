package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * The days a Trends page covers, both ends included. Weeks and months are the calendar's, as on the metric
 * and sleep screens, so the same word always means the same days. The current one may end in the future.
 */
public data class TrendWindow(val start: LocalDate, val end: LocalDate) {
    public val days: List<LocalDate>
        get() = (0..ChronoUnit.DAYS.between(start, end)).map(start::plusDays)

    public companion object {
        /** [count] whole weeks, the last of them [back] blocks of [count] before the one holding [today]. */
        public fun weeks(today: LocalDate, back: Int, firstDay: DayOfWeek, count: Int = 1): TrendWindow {
            val last = today.with(TemporalAdjusters.previousOrSame(firstDay)).minusWeeks(back.toLong() * count)
            return TrendWindow(last.minusWeeks(count - 1L), last.plusDays(6))
        }

        /** The calendar month [back] months before the one holding [today]. */
        public fun month(today: LocalDate, back: Int): TrendWindow {
            val first = today.withDayOfMonth(1).minusMonths(back.toLong())
            return TrendWindow(first, first.plusMonths(1).minusDays(1))
        }
    }
}
