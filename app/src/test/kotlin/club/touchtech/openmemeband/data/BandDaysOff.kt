package club.touchtech.openmemeband.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.concurrent.ConcurrentSkipListMap

/**
 * The calendar of days off of a made-up Band 10. What it takes, keeps and turns down was read in the program of firmware 3.2.7
 * (docs/protocol/spec-weather-music-schedule.md §3.2). No real band has been seen taking one yet.
 */
class BandDaysOff(private val year: () -> Int = { LocalDate.now().year }) {
    /** The days off and the days worked of each year it holds, as the eight digits it was sent. */
    val years = ConcurrentSkipListMap<Int, Pair<List<String>, List<String>>>()

    /** Takes a 17/6, given its Schedule message, and says with what status. */
    fun take(schedule: Message?): Int {
        val calendar = schedule?.message(7) ?: return WRONG
        val of = calendar.int(1) ?: return WRONG
        val off = calendar.all(2).map(::String)
        val worked = calendar.all(3).map(::String)
        if (of !in year()..year() + 1 || off.isEmpty() || worked.isEmpty()) return WRONG
        // With a date it can't read it says yes and keeps nothing.
        if ((off + worked).all { runCatching { LocalDate.parse(it, DIGITS).year == of }.getOrDefault(false) }) {
            years[of] = off to worked
            years.headMap(year()).clear()
        }
        return 0
    }

    /** Whether an alarm for working days rings on [date]. One for days off rings on the others. */
    fun works(date: LocalDate): Boolean {
        val (off, worked) = years[date.year] ?: (emptyList<String>() to emptyList())
        return if (date.dayOfWeek < DayOfWeek.SATURDAY) date.format(DIGITS) !in off else date.format(DIGITS) in worked
    }

    private companion object {
        const val WRONG = 3
        val DIGITS: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT)
    }
}
