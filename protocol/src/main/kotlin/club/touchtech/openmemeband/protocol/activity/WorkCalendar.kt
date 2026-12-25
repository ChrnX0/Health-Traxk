package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.HolidayYear
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Days many people in Brazil don't work, in the order of the year. [national] is a holiday by federal law; the others are
 * the optional days the federal ordinances name (the last one read is Portaria MGI 11.460/2025, for 2026).
 */
public enum class BrazilHoliday(public val national: Boolean, private val on: (Int) -> LocalDate) {
    NEW_YEAR(true, { LocalDate.of(it, 1, 1) }),
    CARNIVAL_MONDAY(false, { easter(it).minusDays(48) }),
    CARNIVAL_TUESDAY(false, { easter(it).minusDays(47) }),
    ASH_WEDNESDAY(false, { easter(it).minusDays(46) }),
    GOOD_FRIDAY(true, { easter(it).minusDays(2) }),
    TIRADENTES(true, { LocalDate.of(it, 4, 21) }),
    LABOUR_DAY(true, { LocalDate.of(it, 5, 1) }),
    CORPUS_CHRISTI(false, { easter(it).plusDays(60) }),
    INDEPENDENCE(true, { LocalDate.of(it, 9, 7) }),
    APARECIDA(true, { LocalDate.of(it, 10, 12) }),
    ALL_SOULS(true, { LocalDate.of(it, 11, 2) }),
    REPUBLIC(true, { LocalDate.of(it, 11, 15) }),
    BLACK_AWARENESS(true, { LocalDate.of(it, 11, 20) }),
    CHRISTMAS_EVE(false, { LocalDate.of(it, 12, 24) }),
    CHRISTMAS(true, { LocalDate.of(it, 12, 25) }),
    NEW_YEARS_EVE(false, { LocalDate.of(it, 12, 31) }),
    ;

    public fun date(year: Int): LocalDate = on(year)
}

/** Easter Sunday of the Gregorian calendar (the Meeus/Jones/Butcher method). */
private fun easter(year: Int): LocalDate {
    val a = year % 19
    val b = year / 100
    val c = year % 100
    val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val m = (a + 11 * h + 22 * l) / 451
    val n = h + l - 7 * m + 114
    return LocalDate.of(year, n / 31, n % 31 + 1)
}

/** Days somebody marked as off, or as worked, from the first to the last; [everyYear] they come back on the same dates. */
public data class MarkedDays(val from: LocalDate, val to: LocalDate, val works: Boolean, val everyYear: Boolean) {
    init {
        require(to >= from) { "Days that end before they start" }
    }

    public operator fun contains(date: LocalDate): Boolean {
        if (!everyYear) return date in from..to
        val length = ChronoUnit.DAYS.between(from, to)
        // One that goes over New Year may have started the year before.
        return date >= from && listOf(date.year, date.year - 1).any { from.withYear(it).let { start -> date in start..start.plusDays(length) } }
    }

    /** The first of these days that isn't before [today], or null when they are over. */
    public fun next(today: LocalDate): LocalDate? = when {
        today in this -> today
        !everyYear -> from.takeIf { it > today }
        else -> maxOf(from, listOf(today.year, today.year + 1).map(from::withYear).first { it > today })
    }
}

/** What somebody does on a day off is not what they do on a day of work, so each is held against the days of its own kind. */
public enum class DayKind {
    WORK, OFF;

    public companion object {
        /** Days of a kind from which they alone say what is usual on it: from 7 a range holds about as many ordinary days as from more. */
        public const val MIN_DAYS: Int = 7
    }
}

/** Those of this [kind], or null when fewer than [least] are, too few to say what is usual on it, or when all are: then every one says it. */
internal fun <T> List<T>.alike(kind: DayKind, least: Int = DayKind.MIN_DAYS, of: (T) -> DayKind): List<T>? =
    filter { of(it) == kind }.takeIf { it.size in least until size }

/** On which dates somebody works: their week, the holidays they keep and the days they marked. */
public data class WorkCalendar(val free: Set<DayOfWeek>, val holidays: Set<BrazilHoliday> = emptySet(), val marked: List<MarkedDays> = emptyList()) {
    /** A day marked as worked wins over everything: it is the exception somebody took the trouble to write down. */
    public fun works(date: LocalDate): Boolean {
        val marks = marked.filter { date in it }
        return when {
            marks.any { it.works } -> true
            marks.isNotEmpty() || holidays.any { it.date(date.year) == date } -> false
            else -> date.dayOfWeek !in free
        }
    }

    public fun kind(date: LocalDate): DayKind = if (works(date)) DayKind.WORK else DayKind.OFF

    /** What the band asks about: the year of [today] and the next. */
    public fun years(today: LocalDate): List<HolidayYear> = listOf(today.year, today.year + 1).map { HolidayYear.of(it, ::works) }
}
