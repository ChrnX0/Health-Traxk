package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * What is usual for this person: the middle of their nights, and the range about nine in ten nights fall in.
 * The one calculation for every screen, score and notice, so that two of them never disagree about what normal
 * is. How it was chosen, on made-up lives of a year: docs/motor-de-descobertas.md.
 *
 * The middle is the mean without the lowest and highest fifth. The spread is a standard deviation after pulling
 * the outer tenths in to the 10th and 90th percentile, scaled back to a normal curve. A few odd nights hardly
 * move either, and unlike a median they don't jump in whole beats when the signal is stored as whole numbers.
 */
public class PersonalRange internal constructor(
    public val metric: NightMetric,
    /** The middle of the nights with the margin on where the true one lies, not where the next night may fall. */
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
        /** One whole week. By then the range already holds nine in ten nights, only wider ([WIDER_WITH_FEW]). */
        public const val MIN_NIGHTS: Int = 7

        /** Days back that still count as "usual" in [before]: six whole weeks, so no day of the week counts double. */
        public const val WINDOW_DAYS: Int = 42

        /** With this many nights and hardly one that isn't marked as unusual, the marked ones are what is usual: a permanent night shift. */
        private const val ALWAYS_UNUSUAL = 28

        /** Nine in ten of a normal curve. */
        private const val WIDTH = 1.645

        /** Standard deviation of a normal curve with its outer tenths pulled in. */
        private const val PULLED_IN_SD = 0.8238

        /** Few nights know neither the middle nor the spread well: 27% wider with 7 nights, 12% with 14, 4% with 42. Within 1% of what Student's t asks for. */
        private const val WIDER_WITH_FEW = 1.6

        /** Standard error of a mean without its outer fifths against that of a plain mean, times 1.96. */
        private const val MIDDLE_MARGIN = 1.07 * 1.96

        /** Null with fewer than [MIN_NIGHTS] usable nights. */
        public fun of(metric: NightMetric, nights: List<Reading>): PersonalRange? {
            val values = nights.usable().map { metric.scaled(it.value) }
            val (centre, spread) = middle(values, metric.step) ?: return null
            val margin = MIDDLE_MARGIN * spread / sqrt(values.size.toDouble())
            return PersonalRange(
                metric,
                Estimate(metric.unscaled(centre), metric.unscaled(centre - margin), metric.unscaled(centre + margin), values.size),
                metric.unscaled(centre - WIDTH * spread),
                metric.unscaled(centre + WIDTH * spread),
                centre,
                spread,
            )
        }

        /** The range [before] tells, for a number that isn't a [NightMetric], can be zero but not less, and is shown whole. */
        public fun wholeBefore(nights: List<Reading>, day: Long, unusual: Set<Long> = emptySet()): IntRange? {
            val (centre, spread) = middle(counted(nights, day, unusual).map { it.value }, step = 1.0) ?: return null
            return (centre - WIDTH * spread).roundToInt().coerceAtLeast(0)..(centre + WIDTH * spread).roundToInt()
        }

        /** The middle of [values] and how far from it a night usually is, [step] at least. */
        private fun middle(values: List<Double>, step: Double): Pair<Double, Double>? {
            if (values.size < MIN_NIGHTS) return null
            val sorted = values.toDoubleArray().apply { sort() }
            val floor = quantile(sorted, 0.1)
            val ceiling = quantile(sorted, 0.9)
            val pulled = sorted.map { it.coerceIn(floor, ceiling) }
            val mean = pulled.average()
            val deviation = sqrt(pulled.sumOf { (it - mean) * (it - mean) } / (sorted.size - 1)) / PULLED_IN_SD
            return trimmedMean(sorted) to maxOf(step, deviation) * (1 + WIDER_WITH_FEW / (sorted.size - 1))
        }

        /** What was usual on the morning of [day], from the nights [counted] for it. */
        public fun before(metric: NightMetric, nights: List<Reading>, day: Long, source: String? = null, unusual: Set<Long> = emptySet()): PersonalRange? =
            of(metric, counted(metric, nights, day, source, unusual))

        /**
         * The nights that tell what was usual on the morning of [day]: those of the [WINDOW_DAYS] before it, without
         * the [unusual] days, and only from the same [source]. The time asleep is the exception: the band works it
         * out, and an import only passes it on. How many there are says how many are still missing.
         */
        public fun counted(metric: NightMetric, nights: List<Reading>, day: Long, source: String? = null, unusual: Set<Long> = emptySet()): List<Reading> =
            within(WINDOW_DAYS, metric, nights, day, source, unusual)

        /** [counted] for a number that isn't a [NightMetric]: every value is one, zero too. */
        public fun counted(nights: List<Reading>, day: Long, unusual: Set<Long>): List<Reading> =
            ordinary(nights.filter { it.day in day - WINDOW_DAYS until day }, unusual)

        /** [counted] over [window] days. Only for what no screen calls usual. */
        internal fun within(window: Int, metric: NightMetric, nights: List<Reading>, day: Long, source: String?, unusual: Set<Long>): List<Reading> =
            ordinary(nights.filter { it.day in day - window until day && (it.source == source || metric == NightMetric.SLEEP_MINUTES) }.usable(), unusual)

        private fun ordinary(recent: List<Reading>, unusual: Set<Long>): List<Reading> {
            val ordinary = recent.filter { it.day !in unusual }
            return if (ordinary.size < MIN_NIGHTS && recent.size >= ALWAYS_UNUSUAL) recent else ordinary
        }
    }
}
