package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.activity.alike
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.pow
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
    /** The kind of day its nights end on, when they all end on one kind because the night told of does. */
    public val of: DayKind? = null,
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

    /** Whether [value] is far enough past the edge to be named as what stood out in a night, see [STANDS_OUT]. */
    public fun standsOut(value: Double): Boolean =
        position(value) != Position.WITHIN && abs(deviation(value)) >= WIDTH * (1 + 2 * STANDS_OUT)

    public companion object {
        /** One whole week. By then the range already holds nine in ten nights, only wider ([WIDER_WITH_FEW]). */
        public const val MIN_NIGHTS: Int = 7

        /** Days back that still count as "usual" in [before]: six whole weeks, so no day of the week counts double. */
        public const val WINDOW_DAYS: Int = 42

        /**
         * How far past the edge of its range a number of the night has to be to be named as what stood out, in widths of that range. Each range
         * leaves out about one common night in ten, so of the eight numbers of a night one is just past its edge in almost half of them.
         */
        internal const val STANDS_OUT: Double = 0.15

        /** With this many nights and hardly one that isn't marked as unusual, the marked ones are what is usual: a permanent night shift. */
        private const val ALWAYS_UNUSUAL = 28

        /** Nine in ten of a normal curve. */
        private const val WIDTH = 1.645

        /** Standard deviation of a normal curve with its outer tenths pulled in. */
        internal const val PULLED_IN_SD = 0.8238

        /** Few nights know neither the middle nor the spread well: 27% wider with 7 nights, 12% with 14, 4% with 42. Within 1% of what Student's t asks for. */
        internal const val WIDER_WITH_FEW = 1.6

        /** Standard error of a mean without its outer fifths against that of a plain mean. */
        internal const val WITHOUT_FIFTHS = 1.07

        /** How far to each side something known 95% of the time reaches, in its spreads. */
        internal const val MARGIN = 1.96

        /** How much a night goes along with the one before it. The same for everybody: worked out from the nights of each, it told no better. */
        internal const val CARRY = 0.3

        /** How much further off the middle of some nights may be, squared, because they go along with each other and it leaves out the outer fifths. */
        private const val MIDDLE_DOUBT = WITHOUT_FIFTHS * WITHOUT_FIFTHS * (1 + CARRY) / (1 - CARRY)

        /** Null with fewer than [MIN_NIGHTS] usable nights. */
        public fun of(metric: NightMetric, nights: List<Reading>): PersonalRange? = of(metric, nights, null)

        private fun of(metric: NightMetric, nights: List<Reading>, kind: DayKind?): PersonalRange? {
            val values = nights.usable().map { metric.scaled(it.value) }
            val (centre, spread) = middle(values, metric.step) ?: return null
            return around(metric, centre, spread, WITHOUT_FIFTHS * spread / sqrt(values.size.toDouble()), values.size, kind)
        }

        /** [doubt] is how far the [centre] itself may be from the true one, in the same spreads as [spread]. */
        private fun around(metric: NightMetric, centre: Double, spread: Double, doubt: Double, nights: Int, kind: DayKind?): PersonalRange = PersonalRange(
            metric,
            Estimate(metric.unscaled(centre), metric.unscaled(centre - MARGIN * doubt), metric.unscaled(centre + MARGIN * doubt), nights),
            metric.unscaled(centre - WIDTH * spread),
            // Oxygen can't go past 100, whatever the spread says.
            metric.unscaled(centre + WIDTH * spread).let { if (metric == NightMetric.SPO2) it.coerceAtMost(100.0) else it },
            centre,
            spread,
            kind,
        )

        /**
         * What is usual for the average of some nights, from what is usual for [each] of them. An average moves less than one night, the less the
         * more nights it has, but it can't be told apart from the middle any better than that middle is known.
         */
        internal fun ofAverage(each: List<PersonalRange>): PersonalRange? {
            if (each.size < 2) return each.firstOrNull()
            val metric = each.first().metric
            val kinds = each.groupBy { it.of }.values
            val even = evened(each.size) * each.map { it.spread * it.spread }.average()
            val doubt = kinds.sumOf { nights ->
                val share = nights.size.toDouble() / each.size
                share * share * nights.first().let { it.spread * it.spread * MIDDLE_DOUBT / it.typical.nights }
            }
            // The average of numbers that lean upwards, as those compared by their logarithm do, is above the middle one.
            val lean = if (metric == NightMetric.HRV) (each.first().spread.let { it * it } - even) / 2 else 0.0
            return around(metric, each.map { it.centre }.average() + lean, sqrt(even + doubt), sqrt(doubt), kinds.sumOf { it.first().typical.nights }, null)
        }

        /** How far the average of so many [nights] in a row usually is from the middle, squared, where one of them alone is at 1. */
        private fun evened(nights: Int): Double =
            (1 + 2 * (1 until nights).sumOf { (1 - it.toDouble() / nights) * CARRY.pow(it) }) / nights

        /** The range [before] tells, for a number that isn't a [NightMetric]. Less than [step] between two days says nothing. */
        public fun rangeBefore(days: List<Reading>, day: Long, unusual: Set<Long>, step: Double): ClosedRange<Double>? =
            rangeOf(counted(days, day, unusual).map { it.value }, step)

        /** The range [values] tell, one for each day that counts. */
        internal fun rangeOf(values: List<Double>, step: Double): ClosedRange<Double>? =
            middle(values, step)?.let { (centre, spread) -> centre - WIDTH * spread..centre + WIDTH * spread }

        /** [rangeOf] for the average over as many as [nights]. It lies around the plain mean: the few that are far off count in an average like any other. */
        internal fun rangeOfAverage(values: List<Double>, nights: Int, step: Double): ClosedRange<Double>? {
            if (nights == 1) return rangeOf(values, step)
            val (_, spread) = middle(values, step) ?: return null
            val margin = WIDTH * spread * sqrt(evened(nights) + MIDDLE_DOUBT / values.size)
            return values.average().let { it - margin..it + margin }
        }

        /**
         * [rangeOf] for a number that goes along with another, as REM does with the time asleep: what the [known] pairs, that other one first,
         * tell of it where that other one is [at], for the average over as many as [nights]. They go by a straight line that never falls, nor rises by
         * more than the other one does.
         */
        internal fun rangeAlong(known: List<Pair<Double, Double>>, at: Double, nights: Int, step: Double): ClosedRange<Double>? {
            val mean = known.sumOf { it.first } / known.size
            val apart = known.sumOf { (x, _) -> (x - mean) * (x - mean) }.coerceAtLeast(step * step)
            val slope = (known.sumOf { (x, y) -> (x - mean) * y } / apart).coerceIn(0.0, 1.0)
            val (centre, spread) = middle(known.map { (x, y) -> y - slope * (x - mean) }, step, learned = 2) ?: return null
            // The further from those known, the less the line says.
            val off = (at - mean) * (at - mean) / apart
            val margin = WIDTH * spread * sqrt(if (nights == 1) 1 + off / (1 + 1.0 / known.size) else evened(nights) + MIDDLE_DOUBT / known.size + off)
            return (centre + slope * (at - mean)).let { it - margin..it + margin }
        }

        /** [rangeBefore] for a number that can be zero but not less, and is shown whole. */
        public fun wholeBefore(nights: List<Reading>, day: Long, unusual: Set<Long> = emptySet()): IntRange? =
            rangeBefore(nights, day, unusual, step = 1.0)?.whole()

        /** [wholeBefore] over [values] that aren't of days, such as weeks. Whoever asks picks which of them count, by the same rules. */
        public fun wholeOf(values: List<Int>): IntRange? = rangeOf(values.map { it.toDouble() }, step = 1.0)?.whole()

        private fun ClosedRange<Double>.whole(): IntRange = start.roundToInt().coerceAtLeast(0)..endInclusive.roundToInt()

        /** The middle of [values] and how far from it a night usually is, [step] at least. [learned] is how many numbers were already taken from them: their mean, and the slope of a line. */
        private fun middle(values: List<Double>, step: Double, learned: Int = 1): Pair<Double, Double>? {
            if (values.size < MIN_NIGHTS) return null
            val sorted = values.toDoubleArray().apply { sort() }
            val floor = quantile(sorted, 0.1)
            val ceiling = quantile(sorted, 0.9)
            val pulled = sorted.map { it.coerceIn(floor, ceiling) }
            val mean = pulled.average()
            val deviation = sqrt(pulled.sumOf { (it - mean) * (it - mean) } / (sorted.size - learned)) / PULLED_IN_SD
            return trimmedMean(sorted) to maxOf(step, deviation) * (1 + WIDER_WITH_FEW / (sorted.size - learned))
        }

        /** What was usual on the morning of [day], from the nights [counted] for it. */
        public fun before(
            metric: NightMetric, nights: List<Reading>, day: Long, source: String? = null, unusual: Set<Long> = emptySet(),
            calendar: WorkCalendar? = null, kind: DayKind? = calendar?.kind(LocalDate.ofEpochDay(day)),
        ): PersonalRange? {
            val all = within(WINDOW_DAYS, metric, nights, day, source, unusual)
            val alike = all.before(kind, metric, calendar)
            return of(metric, alike ?: all, kind.takeIf { alike != null })
        }

        /**
         * The nights that tell what was usual on the morning of [day]: those of the [WINDOW_DAYS] before it, without
         * the [unusual] days, and only from the same [source]. How many there are says how many are still missing.
         *
         * The time asleep is the exception twice. The band works it out, and an import only passes it on, so its source doesn't
         * matter. And when somebody has to get up decides it, so by the [calendar] only the nights before a day of the same kind
         * count, of work or off, from [DayKind.MIN_DAYS] of them on.
         */
        public fun counted(
            metric: NightMetric, nights: List<Reading>, day: Long, source: String? = null, unusual: Set<Long> = emptySet(), calendar: WorkCalendar? = null,
        ): List<Reading> {
            val all = within(WINDOW_DAYS, metric, nights, day, source, unusual)
            return all.before(calendar?.kind(LocalDate.ofEpochDay(day)), metric, calendar) ?: all
        }

        private fun List<Reading>.before(kind: DayKind?, metric: NightMetric, calendar: WorkCalendar?): List<Reading>? =
            if (kind == null || calendar == null || metric != NightMetric.SLEEP_MINUTES) null else alike(kind) { calendar.kind(LocalDate.ofEpochDay(it.day)) }

        /** [counted] for a number that isn't a [NightMetric]: every value is one, zero too. */
        public fun counted(nights: List<Reading>, day: Long, unusual: Set<Long>): List<Reading> =
            ordinary(nights.filter { it.day in day - WINDOW_DAYS until day }, unusual) { it.day }

        /** The [days] that say what is usual of something counted by day, such as the steps: by the same rule as the nights. */
        public fun ordinaryDays(days: Set<Long>, unusual: Set<Long>): Set<Long> = ordinary(days, unusual) { it }.toSet()

        /** [counted] over [window] days. Only for what no screen calls usual. */
        internal fun within(window: Int, metric: NightMetric, nights: List<Reading>, day: Long, source: String?, unusual: Set<Long>): List<Reading> =
            ordinary(nights.filter { it.day in day - window until day && (it.source == source || metric == NightMetric.SLEEP_MINUTES) }.usable(), unusual) { it.day }

        private fun <T> ordinary(recent: Collection<T>, unusual: Set<Long>, day: (T) -> Long): List<T> {
            val ordinary = recent.filter { day(it) !in unusual }
            return if (ordinary.size < MIN_NIGHTS && recent.size >= ALWAYS_UNUSUAL) recent.toList() else ordinary
        }
    }
}
