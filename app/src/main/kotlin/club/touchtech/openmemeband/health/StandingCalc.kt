package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActiveDay
import club.touchtech.openmemeband.protocol.activity.StandingDay
import club.touchtech.openmemeband.protocol.activity.Usual
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.activity.usualOf
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Reads what [StandingDay] needs from the store. Call off the main thread. */
internal object StandingCalc {
    /** An hour with this much of it asleep is not one to stand in. */
    private const val ASLEEP_S = 30 * 60

    /** On how many hours of [date] the band saw the user on their feet, and which; null where it didn't say. */
    data class Day(val date: LocalDate, val count: Int?, val hours: StandingDay?)

    /** [count] days in a row from [first], as known at [now]. */
    fun days(store: HealthStore, first: LocalDate, count: Int, zone: ZoneId, now: Long): List<Day> {
        val from = start(first, zone)
        val to = start(first.plusDays(count.toLong()), zone)
        val readings = store.halfHours(from, to).groupBy { (at, _, _) -> clock(at, zone).toLocalDate() }
        val summaries = store.summariesByDay(first, first.plusDays(count - 1L))
        val sleeps = store.sleeps(from, to).map { Span(it.start, it.end) }
        val current = clock(now, zone)
        val last = store.lastReading()?.let { clock(it, zone) }
        return List(count) { i ->
            val date = first.plusDays(i.toLong())
            val summary = summaries[date]
            val slots = readings[date].orEmpty()
            // The hour of the newest reading was still going on at the last sync: its mark may have come since.
            val cut = last?.takeIf { it.toLocalDate() == date }?.hour
            fun hours(of: List<Triple<Long, Int?, Int?>>) = of.map { clock(it.first, zone).hour }.toSet()
            Day(
                date,
                summary?.standingHours,
                summary?.standingMask?.let { mask ->
                    StandingDay.of(
                        mask,
                        walked = hours(slots.filter { (_, _, steps) -> (steps ?: 0) > 0 }),
                        worn = hours(slots) - setOfNotNull(cut),
                        asleep = (0..23).filter { h -> asleep(date, h, zone, sleeps) }.toSet(),
                        now = if (date == current.toLocalDate()) minOf(current.hour, cut ?: current.hour) else null,
                    )
                },
            )
        }
    }

    /**
     * How many hours are usual on a day like [date], of work or off: the middle of the days that [PersonalRange] counts, of those with
     * the band on for long enough.
     */
    fun usual(store: HealthStore, date: LocalDate, zone: ZoneId, unusual: Set<Long>, calendar: WorkCalendar): Usual? {
        val hours = byDay(store, date.minusDays(PersonalRange.WINDOW_DAYS.toLong()), date.minusDays(1), zone)
        val ordinary = PersonalRange.ordinaryDays(hours.keys.mapTo(HashSet()) { it.toEpochDay() }, unusual)
        return usualOf(hours.filterKeys { it.toEpochDay() in ordinary }, calendar.kind(date), calendar)
    }

    /** The hours of each day from [first] to [last] with the band on for long enough. */
    fun byDay(store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId): Map<LocalDate, Int> {
        val worn = store.wornHalfHours(start(first, zone), start(last.plusDays(1), zone)).groupingBy { clock(it, zone).toLocalDate() }.eachCount()
        val summaries = store.summariesByDay(first, last)
        return worn.filterValues { it >= ActiveDay.WHOLE_DAY_HOURS * 2 }.keys.mapNotNull { day -> summaries[day]?.standingHours?.let { day to it } }.toMap()
    }

    private fun asleep(date: LocalDate, hour: Int, zone: ZoneId, sleeps: List<Span>): Boolean {
        val at = date.atTime(hour, 0)
        val span = Span(at.atZone(zone).toEpochSecond(), at.plusHours(1).atZone(zone).toEpochSecond())
        return sleeps.sumOf { SessionOverlap.shared(it, span) } >= ASLEEP_S
    }

    private fun start(date: LocalDate, zone: ZoneId) = date.atStartOfDay(zone).toEpochSecond()

    private fun clock(time: Long, zone: ZoneId) = Instant.ofEpochSecond(time).atZone(zone)
}
