package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * What is usual for this person: the median night, and the range about nine in ten nights fall in. The one
 * calculation for every screen, so that two of them never disagree about what normal is.
 *
 * The spread is a standard deviation after pulling the outer tenths in to the 10th and 90th percentile, scaled
 * back to a normal curve. A few odd nights hardly move it, and unlike the median deviation it doesn't jump in
 * whole beats when the signal is stored as whole numbers.
 */
public class PersonalRange internal constructor(
    public val metric: NightMetric,
    /** The median night with the margin on where the true middle lies, not where the next night may fall. */
    public val typical: Estimate,
    public val low: Double,
    public val high: Double,
    private val centre: Double,
    private val spread: Double,
) {
    public enum class Position { BELOW, WITHIN, ABOVE }

    /** Compared as the screens print them, so a value never reads "above" a limit shown as the same number. */
    public fun position(value: Double): Position = when {
        printed(value) < printed(low) -> Position.BELOW
        printed(value) > printed(high) -> Position.ABOVE
        else -> Position.WITHIN
    }

    private fun printed(value: Double): Long = (value * if (metric == NightMetric.BREATHING) 10 else 1).roundToLong()

    /** How many spreads [value] is above (or, negative, below) the usual. */
    public fun deviation(value: Double): Double = (metric.scaled(value) - centre) / spread

    public companion object {
        public const val MIN_NIGHTS: Int = 14

        /** Days back that still count as "usual" in [before]. */
        public const val WINDOW_DAYS: Int = 60

        /** Nine in ten of a normal curve. */
        private const val WIDTH = 1.645

        /** Standard deviation of a normal curve with its outer tenths pulled in. */
        private const val PULLED_IN_SD = 0.8238

        /** Standard error of a median against that of a mean, times 1.96. */
        private const val MEDIAN_MARGIN = 1.2533 * 1.96

        /** Null with fewer than [MIN_NIGHTS] usable nights. */
        public fun of(metric: NightMetric, nights: List<Reading>): PersonalRange? {
            val values = nights.usable().map { metric.scaled(it.value) }.toDoubleArray()
            if (values.size < MIN_NIGHTS) return null
            values.sort()
            val centre = quantile(values, 0.5)
            val floor = quantile(values, 0.1)
            val ceiling = quantile(values, 0.9)
            val pulled = values.map { it.coerceIn(floor, ceiling) }
            val mean = pulled.average()
            val spread = maxOf(metric.step, sqrt(pulled.sumOf { (it - mean) * (it - mean) } / (values.size - 1)) / PULLED_IN_SD)
            val margin = MEDIAN_MARGIN * spread / sqrt(values.size.toDouble())
            return PersonalRange(
                metric,
                Estimate(metric.unscaled(centre), metric.unscaled(centre - margin), metric.unscaled(centre + margin), values.size),
                metric.unscaled(centre - WIDTH * spread),
                metric.unscaled(centre + WIDTH * spread),
                centre,
                spread,
            )
        }

        /** What was usual on the morning of [day], from the [WINDOW_DAYS] before it and only from the same [source]. */
        public fun before(metric: NightMetric, nights: List<Reading>, day: Long, source: String? = null): PersonalRange? =
            of(metric, nights.filter { it.day < day && it.day >= day - WINDOW_DAYS && it.source == source })
    }
}
