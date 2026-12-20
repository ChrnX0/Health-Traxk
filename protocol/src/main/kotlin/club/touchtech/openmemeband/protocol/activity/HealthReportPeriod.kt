package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZoneOffset

/** Aggregates selected records without treating an absent night as zero sleep. */
public object HealthReportPeriod {
    public enum class Origin { BAND, IMPORT }
    public data class Night(public val day: LocalDate, public val recordedMinutes: Int?, public val origin: Origin = Origin.BAND)
    public data class Day(public val day: LocalDate, public val hasNight: Boolean, public val recordedMinutes: Int?, public val omitted: Boolean, public val origin: Origin?)
    public data class Average(public val minutes: Int, public val nights: Int)
    public data class Summary(public val days: List<Day>, public val averageMinutes: Int?, public val nightsWithDuration: Int, public val earlier: Average?, public val recent: Average?)
    public data class Workout(public val day: LocalDate, public val durationSeconds: Int?)
    public data class WorkoutSummary(public val workouts: Int, public val totalMinutes: Long, public val withDuration: Int)

    /** Bounds for an overlap query that must include every possible saved offset (±18 hours). */
    public fun sleepQueryBounds(end: LocalDate, days: Int): Pair<Long, Long> {
        require(days in 1..31)
        val first = end.minusDays(days - 1L)
        val from = first.atStartOfDay().toEpochSecond(ZoneOffset.MAX) - 1
        val to = end.plusDays(1).atStartOfDay().toEpochSecond(ZoneOffset.MIN)
        return from to to
    }

    public fun sleep(end: LocalDate, days: Int, nights: List<Night>, excludedDays: Set<LocalDate> = emptySet()): Summary {
        require(days in 1..31)
        val byDay = nights.groupBy { it.day }
        val rows = (days - 1 downTo 0).map { offset ->
            val day = end.minusDays(offset.toLong())
            val sessions = byDay[day].orEmpty()
            val omitted = sessions.isNotEmpty() && day in excludedDays
            val selected = sessions.maxByOrNull { it.recordedMinutes?.takeIf { value -> value >= 0 } ?: -1 }
            Day(day, sessions.isNotEmpty() && !omitted, if (omitted) null else selected?.recordedMinutes?.takeIf { it >= 0 }, omitted, if (omitted) null else selected?.origin)
        }
        val values = rows.mapNotNull { it.recordedMinutes }
        fun average(days: List<Day>): Average? {
            val minutes = days.mapNotNull { it.recordedMinutes }
            return if (minutes.isEmpty()) null else Average(Math.round(minutes.average()).toInt(), minutes.size)
        }
        val split = rows.size / 2
        return Summary(rows, if (values.isEmpty()) null else Math.round(values.average()).toInt(), values.size,
            average(rows.take(split)), average(rows.drop(split)))
    }

    public fun workouts(end: LocalDate, days: Int, workouts: List<Workout>): WorkoutSummary {
        require(days in 1..31)
        val start = end.minusDays(days - 1L)
        val included = workouts.filter { it.day >= start && it.day <= end }
        val durations = included.mapNotNull { it.durationSeconds?.takeIf { value -> value >= 0 } }
        return WorkoutSummary(included.size, durations.sumOf { it.toLong() } / 60, durations.size)
    }
}
