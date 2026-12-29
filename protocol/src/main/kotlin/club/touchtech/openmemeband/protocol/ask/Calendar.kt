package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Which days the words for a time mean, seen from today. What hasn't come yet is told as null. */
internal class Calendar(private val now: AskNow) {
    private val today = now.today

    private fun unit(grain: Grain): ChronoUnit = when (grain) {
        Grain.WEEK -> ChronoUnit.WEEKS
        Grain.MONTH -> ChronoUnit.MONTHS
        Grain.YEAR -> ChronoUnit.YEARS
        else -> ChronoUnit.DAYS
    }

    /** The first day of the week, month or year that [date] is in. */
    fun start(grain: Grain, date: LocalDate = today): LocalDate = when (grain) {
        Grain.WEEK -> date.with(TemporalAdjusters.previousOrSame(now.firstDay))
        Grain.MONTH -> date.withDayOfMonth(1)
        Grain.YEAR -> date.withDayOfYear(1)
        else -> date
    }

    /** The last day of the one that begins on [start], whole. */
    fun end(grain: Grain, start: LocalDate): LocalDate = start.plus(1, unit(grain)).minusDays(1)

    /** The [back]th one before this one, whole. This one goes up to today. */
    fun one(grain: Grain, back: Int = 0): Period {
        val first = start(grain).minus(back.toLong(), unit(grain))
        return Period(first, minOf(today, first.plus(1, unit(grain)).minusDays(1)), grain = grain)
    }

    /** Up to today, so many of them. */
    fun last(count: Int, grain: Grain): Period? {
        if (count !in 1..MOST) return null
        return Period(today.minus(count.toLong(), unit(grain)).plusDays(1), today)
    }

    fun day(date: LocalDate, near: Boolean = false): Period? = Period(date, date, Period.Kind.DAY, grain = Grain.DAY, near = near).takeIf { date <= today }

    /** Whether [period] names the last night by a word of its own, "hoje" or "esta noite". */
    fun lastNight(period: Period): Boolean = period.apart || period.last == today && (period.kind == Period.Kind.NIGHT || period.kind == Period.Kind.DAY && period.near)

    /** The night that ended on [date]. */
    fun night(date: LocalDate, lastOne: Boolean = false): Period? = Period(date, date, Period.Kind.NIGHT, grain = Grain.DAY, night = true, lastOne = lastOne).takeIf { date <= today }

    fun span(first: LocalDate?, last: LocalDate, grain: Grain? = null): Period? =
        if (first != null && first > minOf(last, today)) null else Period(first, minOf(last, today), grain = grain)

    fun since(first: LocalDate): Period? = span(first, today)

    /** The last month of that name that has begun, or that of [year]. */
    fun month(month: Int, year: Int? = null): Period? {
        val first = LocalDate.of(year ?: if (month > today.monthValue) today.year - 1 else today.year, month, 1)
        return span(first, first.plusMonths(1).minusDays(1), Grain.MONTH)
    }

    fun year(year: Int): Period? = span(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), Grain.YEAR)

    /** The third or the half of a year, by its place in it. */
    fun part(months: Int, place: Int, year: Int? = null): Period? {
        val first = LocalDate.of(year ?: today.year, 1 + months * (place - 1), 1).let { if (year == null && it > today) it.minusYears(1) else it }
        return span(first, first.plusMonths(months.toLong()).minusDays(1))
    }

    /** The last day with that date that has come, or that of [year]. Null for one that no calendar has. */
    fun date(day: Int, month: Int? = null, year: Int? = null): LocalDate? {
        if (day !in 1..31 || month != null && month !in 1..12) return null
        // A day alone is of this month or of one of those before it, whichever has it.
        val firsts = when {
            month != null && year != null -> listOf(LocalDate.of(year, month, 1))
            month != null -> (0..8L).map { LocalDate.of(today.year, month, 1).minusYears(it) }
            else -> (0..2L).map { today.withDayOfMonth(1).minusMonths(it) }
        }
        return firsts.firstOrNull { day <= it.lengthOfMonth() && (year != null || it.withDayOfMonth(day) <= today) }?.withDayOfMonth(day)
    }

    /** The last one before today. */
    fun weekday(day: DayOfWeek, weeksMore: Int = 0): LocalDate = today.with(TemporalAdjusters.previous(day)).minusWeeks(weeksMore.toLong())

    /** The last weekend that has begun, up to today. */
    fun weekend(weeksMore: Int = 0): Period {
        val saturday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY)).minusWeeks(weeksMore.toLong())
        return Period(saturday, minOf(today, saturday.plusDays(1)))
    }

    fun holiday(holiday: BrazilHoliday, year: Int? = null): LocalDate = if (year != null) holiday.date(year) else holiday.date(today.year).takeIf { it <= today } ?: holiday.date(today.year - 1)

    /** Around the same date so many of [grain] ago: a day alone says little of a weight, and may have none. */
    fun ago(count: Int, grain: Grain): Period? {
        if (grain == Grain.DAY) return day(today.minusDays(count.toLong()))?.copy(during = last(count, grain))
        val reach = if (grain == Grain.YEAR) 14L else if (grain == Grain.MONTH) 7L else 3L
        val middle = today.minus(count.toLong(), unit(grain))
        return span(middle.minusDays(reach), middle.plusDays(reach))?.copy(during = last(count, grain))
    }

    /** The days that [same] means of [period]. */
    fun earlier(period: Period, same: Sense.SameTime): Period {
        val first = period.first?.minus(1, unit(same.grain))
        val whole = period.grain?.takeIf { same.whole && it != Grain.DAY }
        val last = if (whole != null && first != null) first.plus(1, unit(whole)).minusDays(1) else period.last.minus(1, unit(same.grain))
        return period.copy(first = first, last = last, ends = null, grain = period.grain?.takeIf { it == Grain.DAY || whole != null }, near = false, during = null)
    }

    /** What came just before [period], of the same kind and as long. */
    fun before(period: Period): Period? {
        val first = period.first ?: return null
        val grain = period.grain
        if (grain == Grain.WEEK || grain == Grain.MONTH || grain == Grain.YEAR) {
            val earlier = first.minus(1, unit(grain))
            return period.copy(first = earlier, last = first.minusDays(1), ends = null)
        }
        val days = ChronoUnit.DAYS.between(first, period.last) + 1
        return period.copy(first = first.minusDays(days), last = period.last.minusDays(days), ends = null, near = false)
    }

    /** The time just before [span]: the whole week, month or year before one of these, which may go only up to today, or else as many days. Null where it has no beginning. */
    fun before(span: Span): Span? {
        val first = span.first ?: return null
        val grain = listOf(Grain.WEEK, Grain.MONTH, Grain.YEAR).firstOrNull { first == start(it, first) && end(it, first).let { end -> span.last == end || span.last == today && today < end } }
        val earlier = if (grain != null) first.minus(1, unit(grain)) else first.minusDays(ChronoUnit.DAYS.between(first, span.last) + 1)
        return Span(earlier, first.minusDays(1))
    }

    private companion object {
        /** More than anybody has lived through. */
        const val MOST = 50_000
    }
}
