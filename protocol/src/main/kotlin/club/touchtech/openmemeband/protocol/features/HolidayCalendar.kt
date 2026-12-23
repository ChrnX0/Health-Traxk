package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * How one year differs from the plain week, the way the band keeps it: Monday to Friday are worked except for the
 * dates in [off], and the weekend is free except for the dates in [worked].
 */
public data class HolidayYear(val year: Int, val off: List<LocalDate>, val worked: List<LocalDate>) {
    public companion object {
        /** The [year] of somebody who works on the dates [works] says. */
        public fun of(year: Int, works: (LocalDate) -> Boolean): HolidayYear {
            val dates = HolidayCalendar.datesOf(year).map { it to works(it) }.toList()
            return HolidayYear(
                year,
                off = dates.filter { (date, worked) -> HolidayCalendar.inWeek(date) && !worked }.map { it.first },
                worked = dates.filter { (date, worked) -> !HolidayCalendar.inWeek(date) && worked }.map { it.first },
            )
        }
    }
}

/**
 * The calendar behind the alarm repeats "working days" and "days off" (type 17, Command field 19). The band asks for
 * this year and the next with a 17/7 each, at most once a day, and keeps what a 17/6 tells it. See the spec §3.2.
 */
public object HolidayCalendar {
    /** 17/6: replaces what the band has for the year. */
    public fun answer(year: HolidayYear): ByteArray {
        // The band turns down an empty list. It never looks for a weekend among the days off, nor for a weekday among the ones worked.
        val off = year.off.ifEmpty { listOf(harmless(year, week = false, not = year.worked)) }
        val worked = year.worked.ifEmpty { listOf(harmless(year, week = true, not = year.off)) }
        val calendar = ProtoWriter().uint(1, year.year)
        off.sorted().forEach { calendar.string(2, it.format(DATE)) }
        worked.sorted().forEach { calendar.string(3, it.format(DATE)) }
        return ProtoWriter().uint(1, Alarms.TYPE).uint(2, SUB_ANSWER)
            .message(Alarms.F_COMMAND, ProtoWriter().message(F_CALENDAR, calendar)).toByteArray()
    }

    /** The calendar in a command made by [answer], without the dates it had to add. Null for anything else. */
    public fun read(command: ByteArray): HolidayYear? = runCatching {
        val calendar = ProtoMessage.parse(command).takeIf { it.int(1) == Alarms.TYPE && it.int(2) == SUB_ANSWER }
            ?.message(Alarms.F_COMMAND)?.message(F_CALENDAR) ?: return null
        fun dates(field: Int, week: Boolean) = calendar.strings(field).map { LocalDate.parse(it, DATE) }.filter { inWeek(it) == week }
        HolidayYear(calendar.int(1) ?: return null, off = dates(2, week = true), worked = dates(3, week = false))
    }.getOrNull()

    /** A date for a list that has none. The other list only has all of them when somebody works every day, or never. */
    private fun harmless(year: HolidayYear, week: Boolean, not: List<LocalDate>): LocalDate {
        val dates = datesOf(year.year).filter { inWeek(it) == week }
        return dates.firstOrNull { it !in not } ?: dates.first()
    }

    /** The year a 17/7 with [value] is about. A band whose clock was never set counts from 1970. */
    public fun yearAsked(value: Int, today: LocalDate): Int = when (value) {
        0, EPOCH -> today.year
        EPOCH + 1 -> today.year + 1
        else -> value
    }

    /** Whether a band that holds [years] counts [date] as a working day. */
    public fun isWorkday(date: LocalDate, years: List<HolidayYear>): Boolean {
        val year = years.firstOrNull { it.year == date.year }
        return if (inWeek(date)) year == null || date !in year.off else year != null && date in year.worked
    }

    internal fun datesOf(year: Int): Sequence<LocalDate> =
        generateSequence(LocalDate.of(year, 1, 1)) { it.plusDays(1) }.takeWhile { it.year == year }

    internal fun inWeek(date: LocalDate): Boolean = date.dayOfWeek < DayOfWeek.SATURDAY

    /** The band reads nothing but eight digits, and keeps none of the list when one date is written otherwise. */
    private val DATE = DateTimeFormatter.BASIC_ISO_DATE
    private const val EPOCH = 1970

    internal const val SUB_ANSWER = 6
    internal const val SUB_ASK = 7
    internal const val F_CALENDAR = 7
}
