package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.abs
import kotlin.math.atanh
import kotlin.math.sqrt

/**
 * Two of the user's own daily numbers held against each other. It answers "do they go together?", never "does one
 * cause the other", and stays with "no" unless chance would rarely do the same.
 */
public object TwoMeasures {
    public const val MIN_DAYS: Int = 21

    public enum class Kind { TOO_FEW, NONE, TOGETHER, OPPOSITE }

    /**
     * [days] have both numbers. [whenHigh] and [whenLow] are the middle value of the second one over the third of
     * those days with the highest and the lowest first one.
     */
    public data class Result(val kind: Kind, val days: Int, val whenHigh: Double?, val whenLow: Double?)

    /** Both keyed by day. With a [lag] of one, the second number is the next day's. */
    public fun compare(first: Map<Long, Double>, second: Map<Long, Double>, lag: Int = 0): Result {
        val days = first.keys.filter { it + lag in second }.sorted()
        val n = days.size
        if (n < MIN_DAYS) return Result(Kind.TOO_FEW, n, null, null)
        val a = days.map { first.getValue(it) }
        val b = days.map { second.getValue(it + lag) }
        val order = a.indices.sortedBy { a[it] }
        val low = median(order.take(n / 3).map { b[it] })
        val high = median(order.takeLast(n / 3).map { b[it] })
        val ra = ranks(a)
        val rb = ranks(b)
        val rho = correlation(ra, rb) ?: return Result(Kind.NONE, n, high, low)
        // Days in a row resemble each other, so a slow drift in both would pass for a link: fewer days count.
        val together = (1..DRIFT_DAYS).sumOf { d -> (follow(days, ra, d) * follow(days, rb, d)).coerceAtLeast(0.0) * (1.0 - d.toDouble() / n) }
        val effective = (n / (1 + 2 * together)).coerceAtLeast(4.0)
        val z = atanh(rho.coerceIn(-0.999, 0.999)) * sqrt(effective - 3) / RANK_SPREAD
        val kind = when {
            abs(z) < CLEAR || abs(rho) < SMALLEST -> Kind.NONE
            rho > 0 -> Kind.TOGETHER
            else -> Kind.OPPOSITE
        }
        return Result(kind, n, high, low)
    }

    /** How much a day's rank says about the rank [apart] days later. */
    private fun follow(days: List<Long>, ranks: List<Double>, apart: Int): Double {
        val at = days.withIndex().associate { (i, d) -> d to i }
        val pairs = days.indices.mapNotNull { i -> at[days[i] + apart]?.let { i to it } }
        if (pairs.size < 10) return 0.0
        return correlation(pairs.map { ranks[it.first] }, pairs.map { ranks[it.second] }) ?: 0.0
    }

    /** Equal values share the middle of their places. */
    private fun ranks(values: List<Double>): List<Double> {
        val order = values.indices.sortedBy { values[it] }
        val out = DoubleArray(values.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && values[order[j + 1]] == values[order[i]]) j++
            for (k in i..j) out[order[k]] = (i + j) / 2.0
            i = j + 1
        }
        return out.toList()
    }

    private fun correlation(x: List<Double>, y: List<Double>): Double? {
        val mx = x.average()
        val my = y.average()
        val sx = x.sumOf { (it - mx) * (it - mx) }
        val sy = y.sumOf { (it - my) * (it - my) }
        if (sx <= 0 || sy <= 0) return null
        return x.indices.sumOf { (x[it] - mx) * (y[it] - my) } / sqrt(sx * sy)
    }

    private fun median(values: List<Double>): Double = values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    /** One pair in a hundred gets past this by chance: people try many pairs here. */
    private const val CLEAR = 2.576
    private const val RANK_SPREAD = 1.03
    private const val SMALLEST = 0.2
    private const val DRIFT_DAYS = 14
}
