package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActiveDay
import club.touchtech.openmemeband.protocol.activity.ActiveWeek
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Reads what [ActiveWeek] needs from the store. Call off the main thread. */
internal object ActiveCalc {
    /**
     * [count] weeks in a row, oldest first, the first one beginning on [first], as known at [now]. [sessions] are the
     * strength sessions the user wrote down, which count for the days the band recorded none, unless they were only warmed up for.
     */
    fun weeks(
        store: HealthStore, first: LocalDate, count: Int, zone: ZoneId, maxHeartRate: Int?, sessions: List<StrengthLog.Session>, now: Long,
    ): List<ActiveWeek> {
        fun start(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        fun dateOf(time: Long) = Instant.ofEpochSecond(time).atZone(zone).toLocalDate()
        val from = start(first)
        val to = start(first.plusWeeks(count.toLong()))
        // Also one that ended as the first day began: its last minute may be told in the first record of that day.
        val workouts = store.workoutsIn(from - 60, to)
        val spans = workouts.map { Span(it.start, it.end) }
        // In a workout the last minute's code is in the record after it.
        val readings = ActivityIntensity.levels(store.maybeActive(from, to + 60, maxHeartRate).map { it.first }, spans, maxHeartRate)
        val worn = store.wornHalfHours(from, to)
        val strength = workouts.filter { Sports.of(it).category == Sports.Category.STRENGTH }.map { dateOf(it.start) }.toSet() +
            sessions.filter { it.work().setCount > 0 }.map { dateOf(it.start) }
        val today = dateOf(now)
        return List(count) { week ->
            ActiveWeek(
                List(7) { i ->
                    val date = first.plusDays(week * 7L + i)
                    ActiveDay.of(date, start(date), start(date.plusDays(1)), now, readings, spans, worn, date in strength)
                },
                today,
            )
        }
    }

    /** What each day from [first] to [last] was worth, as its week adds it up. Only the ones measured long enough to be held against each other. */
    fun byDay(store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId, maxHeartRate: Int?): Map<LocalDate, Int> =
        weeks(store, first, ChronoUnit.WEEKS.between(first, last).toInt() + 1, zone, maxHeartRate, emptyList(), last.plusDays(1).atStartOfDay(zone).toEpochSecond())
            .flatMap { it.days }.filter { it.coveragePercent == 100 }.mapNotNull { day -> day.minutes?.let { day.date to it.points } }.toMap()
}
