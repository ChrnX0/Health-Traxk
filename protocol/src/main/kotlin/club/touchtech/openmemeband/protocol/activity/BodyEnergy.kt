package club.touchtech.openmemeband.protocol.activity

/**
 * A day of the band's own body-energy score (daily details G5, 1–100): where it stood and how much was
 * gained and spent on the way. The score is the band's estimate; nothing here is worked out by the app.
 */
public data class BodyEnergy(
    val first: Int,
    val last: Int,
    /** Second of the day of the [last] reading. */
    val lastSecond: Int,
    val high: Int,
    val low: Int,
    val gained: Int,
    val spent: Int,
) {
    public companion object {
        /** From (second of the day, score) readings in any order; null without any. */
        public fun of(readings: List<Pair<Int, Int>>): BodyEnergy? {
            if (readings.isEmpty()) return null
            val sorted = readings.sortedBy { it.first }
            val steps = sorted.zipWithNext { a, b -> b.second - a.second }
            return BodyEnergy(
                first = sorted.first().second,
                last = sorted.last().second,
                lastSecond = sorted.last().first,
                high = sorted.maxOf { it.second },
                low = sorted.minOf { it.second },
                gained = steps.filter { it > 0 }.sum(),
                spent = -steps.filter { it < 0 }.sum(),
            )
        }

        /** The reading closest to [second], if one is within [within] seconds of it. */
        public fun near(readings: List<Pair<Int, Int>>, second: Int, within: Int = 1800): Int? =
            readings.minByOrNull { kotlin.math.abs(it.first - second) }
                ?.takeIf { kotlin.math.abs(it.first - second) <= within }?.second
    }
}
