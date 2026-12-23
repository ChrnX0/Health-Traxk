package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate

/** Comparison of recorded sleep starts, grouped by the evening they belong to. */
public object SleepRoutineComparison {
    public data class Start(public val day: LocalDate, public val localMinute: Int, public val durationMinutes: Long = 0)
    public data class Result(public val recentMinute: Int, public val earlierMinute: Int, public val differenceMinutes: Int, public val recentNights: Int, public val earlierNights: Int)

    private const val NOON = 720

    public fun compare(today: LocalDate, starts: List<Start>): Result? {
        // Bed at 00:10 is still the evening before; by calendar date it would share a day with the next bedtime at 23:50.
        val unique = starts.filter { it.localMinute in 0 until 1440 }
            .map { if (it.localMinute < NOON) it.copy(day = it.day.minusDays(1)) else it }.groupBy { it.day }.values.map { sessions ->
            sessions.maxBy { it.durationMinutes }
        }
        val recent = unique.filter { it.day >= today.minusDays(7) && it.day < today }.map { it.localMinute }
        val earlier = unique.filter { it.day >= today.minusDays(14) && it.day < today.minusDays(7) }.map { it.localMinute }
        val a = SleepTiming.from(recent) ?: return null
        val b = SleepTiming.from(earlier) ?: return null
        return Result(a.typicalMinute, b.typicalMinute, b.difference(a.typicalMinute), a.nights, b.nights)
    }
}
