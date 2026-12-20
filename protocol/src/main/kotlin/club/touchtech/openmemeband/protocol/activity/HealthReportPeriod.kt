package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate

/** Aggregates selected records without treating an absent night as zero sleep. */
public object HealthReportPeriod {
    public data class Night(public val day: LocalDate, public val recordedMinutes: Int?)
    public data class Day(public val day: LocalDate, public val hasNight: Boolean, public val recordedMinutes: Int?, public val omitted: Boolean)
    public data class Summary(public val days: List<Day>, public val averageMinutes: Int?, public val nightsWithDuration: Int)

    public fun sleep(end: LocalDate, days: Int, nights: List<Night>, excludedDays: Set<LocalDate> = emptySet()): Summary {
        require(days in 1..31)
        val byDay = nights.groupBy { it.day }
        val rows = (days - 1 downTo 0).map { offset ->
            val day = end.minusDays(offset.toLong())
            val sessions = byDay[day].orEmpty()
            val omitted = sessions.isNotEmpty() && day in excludedDays
            val durations = sessions.mapNotNull { it.recordedMinutes?.takeIf { value -> value >= 0 } }
            Day(day, sessions.isNotEmpty() && !omitted, if (omitted) null else durations.maxOrNull(), omitted)
        }
        val values = rows.mapNotNull { it.recordedMinutes }
        return Summary(rows, if (values.isEmpty()) null else Math.round(values.average()).toInt(), values.size)
    }
}
