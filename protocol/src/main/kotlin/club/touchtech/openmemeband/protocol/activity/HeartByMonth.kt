package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutStory.Effort
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The heart rate of a runner at one pace, month by month. Every run is carried to [paceS], the middle pace of them all in seconds a kilometre, along
 * the line of [HeartAtPace]. In 45 recreational runners who trained for 28 weeks, the speed that they had for their heart rate in everyday runs went up
 * together with their peak speed on a treadmill, not closely (r from 0.43 to 0.61; Vesterinen et al. 2014, https://doi.org/10.1519/JSC.0000000000000349).
 */
public data class HeartByMonth(val paceS: Int, val months: List<Month>, val change: Change?) {
    /** The [runs] of a month, oldest first, each with what it comes to at the pace. */
    public data class Month(val month: YearMonth, val runs: List<HeartAtPace.Run>) {
        internal val mean: Double? = runs.map { it.bpm }.average().takeIf { runs.size >= MIN_RUNS }

        /** The mean of its runs, or null with less than [MIN_RUNS] of them. */
        val bpm: Int? get() = mean?.roundToInt()
    }

    /** How many [beats] the month [to] has more than the month [from]. Unless it [differs], that is what one run has more than another anyway. */
    public data class Change(val from: YearMonth, val to: YearMonth, val beats: Int, val differs: Boolean)

    public companion object {
        public const val MIN_RUNS: Int = 4

        /** The [count] months up to the one of [today], from [runs] of one sport and the [resting] heart rate that was usual then. Null when that isn't known, or without a run to show. */
        public fun of(runs: List<Effort>, resting: Int?, today: LocalDate, zone: ZoneId, count: Int): HeartByMonth? {
            val standing = HeartAtPace.standing(resting ?: return null)
            val last = YearMonth.from(today)
            val first = last.minusMonths(count - 1L)
            val known = runs.sortedBy { it.start }.mapNotNull { run ->
                val month = YearMonth.from(Instant.ofEpochSecond(run.start).atZone(zone)).takeIf { it in first..last && run.seconds >= LEAST_S }
                val pace = run.paceS?.takeIf { it > 0 }
                val bpm = run.avgHr?.takeIf { it > standing }
                if (month == null || pace == null || bpm == null) null else Known(month, run.start, pace, bpm)
            }
            if (known.isEmpty()) return null
            val pace = (DayRibbon.median(known.map { it.paceS.toDouble() }) / 10).roundToInt() * 10
            val near = known.filter { abs(it.paceS - pace) <= pace * NEAR }.groupBy({ it.month }) {
                HeartAtPace.Run(it.start, HeartAtPace.carried(it.bpm, standing, it.paceS, pace).roundToInt())
            }
            if (near.isEmpty()) return null
            val months = List(count) { i -> first.plusMonths(i.toLong()).let { Month(it, near[it].orEmpty()) } }
            return HeartByMonth(pace, months, change(months))
        }

        private class Known(val month: YearMonth, val start: Long, val paceS: Int, val bpm: Int)

        /** The last month with a mean against the one nearest to three months before it, and the older of two as near. */
        private fun change(months: List<Month>): Change? {
            val told = months.filter { it.mean != null }
            val to = told.lastOrNull() ?: return null
            val at = months.indexOf(to) - APART
            val from = told.dropLast(1).minByOrNull { abs(months.indexOf(it) - at) } ?: return null
            // How much one run differs from another in the same month, by all the months with more than one.
            val free = months.sumOf { (it.runs.size - 1).coerceAtLeast(0) }
            val spread = sqrt(months.sumOf { m -> m.runs.map { it.bpm }.let { v -> v.sumOf { (it - v.average()) * (it - v.average()) } } } / free)
            val chance = (1.96 + 2.9 / free) * spread * sqrt(1.0 / to.runs.size + 1.0 / from.runs.size)
            return Change(from.month, to.month, to.bpm!! - from.bpm!!, abs(to.mean!! - from.mean!!) >= maxOf(LEAST_BEATS, chance))
        }

        // What follows is the app's choice. By the rule of [change], 4 to 5 in 100 made-up runners whose heart rate stayed the same are told of a change.

        /** Shorter runs have hardly left the minutes in which the heart rate is still rising. */
        private const val LEAST_S = 900

        /** The share of the pace up to which a run is carried. */
        private const val NEAR = 0.2
        private const val APART = 3
        private const val LEAST_BEATS = 3.0
    }
}
