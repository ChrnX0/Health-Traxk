package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The day a signal settled on another level. The nights are ranked (so wild nights weigh no more than others),
 * every day is tried as the turning point, and the best one counts only when the same nights in another order
 * hardly ever give one as good. They are reordered in whole weeks, longer runs in a longer history, which keeps
 * weekends and slow swings together. A difference below [NightMetric.noticeable] is not reported.
 */
public object ChangeDay {
    public enum class Cause { SOURCE, FIRMWARE }

    /** Something other than the body that changes numbers on [day]. */
    public data class Marker(val day: Long, val cause: Cause)

    public data class Change(
        val metric: NightMetric,
        /** The first night on the new level, and the days it may as well have been. */
        val day: Long,
        val earliest: Long,
        val latest: Long,
        /** Typical value on either side, up to the next change. */
        val before: Double,
        val after: Double,
        /** [after] minus [before]. */
        val shift: Estimate,
        /** What else happened around then. Not empty means the body may have had no part in it. */
        val suspects: List<Marker>,
    )

    public data class Result(
        val changes: List<Change>,
        /** Usable nights per signal, and the signals with enough of them ([MIN_NIGHTS]) to look. */
        val nights: Map<NightMetric, Int>,
        val searched: Set<NightMetric>,
    )

    public const val MIN_NIGHTS: Int = 42

    /** A level has to last this many nights. */
    public const val MIN_SIDE: Int = 14

    private const val RUN = 7
    private const val ORDERS = 999
    private const val DRAWS = 400
    private const val CHANCE = 0.05
    private const val NEAR_DAYS = 2

    /** Changes of source are read from the readings; [markers] adds what only the caller knows, such as firmware updates. */
    public fun find(history: Map<NightMetric, List<Reading>>, markers: List<Marker> = emptyList()): Result {
        val usable = history.mapValues { (_, nights) -> nights.usable().sortedBy { it.day } }
        val searched = usable.filterValues { it.size >= MIN_NIGHTS }
        val changes = searched.flatMap { (metric, nights) -> changes(metric, nights, markers, CHANCE / searched.size) }
        return Result(changes.sortedBy { it.day }, usable.mapValues { it.value.size }, searched.keys)
    }

    private fun changes(metric: NightMetric, nights: List<Reading>, markers: List<Marker>, chance: Double): List<Change> {
        val values = nights.map { it.value }.toDoubleArray()
        val random = Random(values.size)
        val cuts = sortedSetOf<Int>()
        fun search(from: Int, to: Int) {
            if (to - from < MIN_NIGHTS) return
            val points = turningPoints(values.copyOfRange(from, to), chance, random).map { from + it }
            if (points.isEmpty()) return
            val sides = (listOf(from) + points + to).zipWithNext()
            val levels = sides.map { (a, b) -> trimmedMean(values.copyOfRange(a, b)) }
            if (levels.zipWithNext().any { (a, b) -> abs(b - a) < metric.noticeable.from(a) }) return
            cuts += points
            sides.forEach { (a, b) -> search(a, b) }
        }
        search(0, values.size)
        val moved = nights.zipWithNext().filter { (a, b) -> a.source != b.source }.map { (_, b) -> Marker(b.day, Cause.SOURCE) }
        val edges = listOf(0) + cuts + values.size
        return edges.windowed(3).map { (from, cut, to) -> describe(metric, nights, from, cut, to, moved + markers, random) }
    }

    private fun describe(metric: NightMetric, nights: List<Reading>, from: Int, cut: Int, to: Int, markers: List<Marker>, random: Random): Change {
        val left = nights.subList(from, cut).map { it.value }.toDoubleArray()
        val right = nights.subList(cut, to).map { it.value }.toDoubleArray()
        val before = trimmedMean(left)
        val after = trimmedMean(right)
        val shifts = DoubleArray(DRAWS)
        val points = DoubleArray(DRAWS)
        for (i in 0 until DRAWS) {
            val l = redraw(left, RUN, random)
            val r = redraw(right, RUN, random)
            shifts[i] = trimmedMean(r) - trimmedMean(l)
            points[i] = best(ranks(l + r)).first.toDouble()
        }
        shifts.sort()
        points.sort()
        val earliest = nights[from + minOf(cut - from, quantile(points, 0.025).toInt())].day
        val latest = nights[from + maxOf(cut - from, quantile(points, 0.975).toInt())].day
        val shift = after - before
        return Change(
            metric, nights[cut].day, earliest, latest, before, after,
            Estimate(shift, minOf(shift, quantile(shifts, 0.025)), maxOf(shift, quantile(shifts, 0.975)), to - from),
            markers.filter { it.day in earliest - NEAR_DAYS..latest + NEAR_DAYS }.sortedBy { it.day },
        )
    }

    /**
     * One day that splits the nights, or else the two ends of a stretch on another level: when the signal comes
     * back to where it was, no single day sets the two sides apart. Two questions, so each gets half the chance.
     */
    private fun turningPoints(values: DoubleArray, chance: Double, random: Random): List<Int> {
        val ranks = ranks(values)
        val run = maxOf(1, (values.size / 10.0 / RUN).roundToInt()) * RUN
        fun rare(size: Double, measure: (DoubleArray) -> Double): Boolean {
            if (size <= 0.0) return false
            val allowed = (chance / 2 * (ORDERS + 1)).toInt() - 1
            var asGood = 0
            repeat(ORDERS) {
                if (measure(reorder(ranks, run, random)) >= size - 1e-9 && ++asGood > allowed) return false
            }
            return asGood <= allowed
        }
        val (cut, size) = best(ranks)
        if (rare(size) { best(it).second }) return listOf(cut)
        if (values.size < 3 * MIN_SIDE) return emptyList()
        val stretch = stretch(ranks)
        return if (rare(stretch.third) { stretch(it).third }) listOf(stretch.first, stretch.second) else emptyList()
    }

    /** The stretch, with [MIN_SIDE] nights in it and on both sides, that is furthest from the rest, and how far. */
    private fun stretch(ranks: DoubleArray): Triple<Int, Int, Double> {
        val n = ranks.size
        val mean = (n + 1) / 2.0
        val sums = DoubleArray(n + 1)
        for (i in 0 until n) sums[i + 1] = sums[i] + ranks[i] - mean
        // The same for every start, so it is worked out once per length.
        val weight = DoubleArray(n + 1) { if (it in 1 until n) 1 / sqrt(it.toDouble() * (n - it)) else 0.0 }
        var from = 0
        var to = 0
        var size = -1.0
        for (a in MIN_SIDE..n - 2 * MIN_SIDE) for (b in a + MIN_SIDE..n - MIN_SIDE) {
            val here = abs(sums[b] - sums[a]) * weight[b - a]
            if (here > size) {
                size = here
                from = a
                to = b
            }
        }
        return Triple(from, to, size)
    }

    /** The cut that sets the two sides furthest apart, and how far. */
    private fun best(ranks: DoubleArray): Pair<Int, Double> {
        val n = ranks.size
        val mean = (n + 1) / 2.0
        var sum = 0.0
        var cut = MIN_SIDE
        var size = -1.0
        for (k in 1..n - MIN_SIDE) {
            sum += ranks[k - 1] - mean
            if (k < MIN_SIDE) continue
            val here = abs(sum) / sqrt(k.toDouble() * (n - k))
            if (here > size) {
                size = here
                cut = k
            }
        }
        return cut to size
    }

    /** 1 for the lowest; equal values share the middle of their ranks. */
    private fun ranks(values: DoubleArray): DoubleArray {
        val order = values.indices.sortedBy { values[it] }
        val out = DoubleArray(values.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && values[order[j + 1]] == values[order[i]]) j++
            for (k in i..j) out[order[k]] = (i + j) / 2.0 + 1
            i = j + 1
        }
        return out
    }
}
