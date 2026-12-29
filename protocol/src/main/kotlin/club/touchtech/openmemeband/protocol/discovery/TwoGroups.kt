package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.MARGIN
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.PULLED_IN_SD
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.WITHOUT_FIFTHS
import kotlin.math.IEEErem
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** What of a day or of a night is compared, and how. */
internal class Scale(
    /** The smallest spread believed, on the scale it is compared on. */
    val step: Double,
    val noticeable: Noticeable,
    /** How much of what sets a day apart the next one usually still has. */
    val carry: Double,
    /** Whose scale it is compared on, where that isn't its own. */
    private val metric: NightMetric? = null,
    /** Whether a longer night has more of it. */
    val byLength: Boolean = false,
    /** Whether it is a minute of the day, for the clock goes round at midnight. */
    val ofClock: Boolean = false,
) {
    fun scaled(value: Double): Double = metric?.scaled(value) ?: value
    fun unscaled(value: Double): Double = metric?.unscaled(value) ?: value
}

/**
 * Some days held against others, one number at a time. The one account of [Habits], for nights, and of [DayNumbers], for days, so that both ask as much
 * of a difference before they tell it. What it takes into account, and why, is told there.
 */
internal object TwoGroups {
    /** Days of the other group that a day needs around it to be held against them. */
    const val MIN_AROUND = 3

    /** How much of what is told may not be there. */
    private const val FALSE_SHARE = 0.05

    /** Days followed by the next one that are needed to see how much of a day the next one has. */
    private const val MIN_FOLLOWED = 15
    private const val MOST_CARRY = 0.95
    private const val DAY = 24 * 60.0

    /** The number of a [day], on the scale it is compared on. [off] says on which kind of day, [source] who measured it, and [length] how long the night was. */
    class Point(val day: Long, val off: Boolean, val source: String?, var value: Double, val length: Double = 0.0)

    /**
     * [with] is the middle of the days with it, [without] what the same days would be without it, and [by] the first less the second, from so many days with it.
     * A difference from [without] is worth a word from [noticeable] on, in the unit of the number.
     */
    class Told(val answer: Habits.Answer, val with: Double, val without: Double, val by: Estimate, val noticeable: Double)

    class Compared(private val scale: Scale, private val with: Double, private val apart: Double, private val chance: Double, private val free: Double, private val days: Int) {
        /** How often luck alone brings days so far apart. */
        val byLuck: Double = (apart / chance).let { t -> tails(shrink(free) * sqrt(free * ln(1 + t * t / free))) }

        fun told(limit: Double): Told {
            // The same way back, so that the margin leaves out "nothing" when luck does.
            val margin = margin(chance, free)
            val middle = scale.unscaled(with)
            fun by(apart: Double) = middle - scale.unscaled(with - apart)
            val by = Estimate(by(apart), by(apart - margin), by(apart + margin), days)
            val without = middle - by.value
            val noticeable = scale.noticeable.from(without)
            val answer = when {
                by.low > -noticeable && by.high < noticeable -> Habits.Answer.ALIKE
                byLuck > limit || abs(by.value) < noticeable -> Habits.Answer.UNKNOWN
                by.value > 0 -> Habits.Answer.HIGHER
                else -> Habits.Answer.LOWER
            }
            return if (scale.ofClock) Told(answer, middle.mod(DAY), without.mod(DAY), by, noticeable) else Told(answer, middle, without, by, noticeable)
        }
    }

    /**
     * How sure the numbers of each group of comparisons have to be, going by how often luck alone brings each of them: [byLuck], one list for each group.
     *
     * Each group is first looked at as a whole (Simes 1986, Biometrika 73:751), and then its numbers, the more strictly the fewer groups stand out. So about
     * one in twenty of what is told is luck in each of them, and not only in all of them together (Benjamini and Bogomolov 2014, J R Stat Soc B 76:297). In
     * one heap, a habit that changes every number of the night would let the others tell what isn't there.
     */
    fun limits(byLuck: List<List<Double>>): List<Double> {
        val whole = byLuck.mapNotNull { of -> of.sorted().withIndex().minOfOrNull { (i, p) -> p * of.size / (i + 1) } }
        val stands = limit(whole, FALSE_SHARE)
        val share = FALSE_SHARE * whole.count { it <= stands } / maxOf(1, whole.size)
        // One that doesn't stand out has no number that does: by its whole it needs more than this share.
        return byLuck.map { limit(it, share) }
    }

    /** How sure each has to be by all of them, for so large a [share] of those told to be luck (Benjamini and Hochberg 1995, J R Stat Soc B 57:289). */
    private fun limit(byLuck: List<Double>, share: Double): Double {
        val sorted = byLuck.sorted()
        return sorted.filterIndexed { i, p -> p <= share * (i + 1) / sorted.size }.lastOrNull() ?: 0.0
    }

    /** Clock times go round at midnight: these [minutes] are told from the one closest to all the others. */
    fun unrolled(minutes: List<Double>): List<Double> {
        val base = minutes.minBy { m -> minutes.sumOf { abs((it - m).IEEErem(DAY)) } }
        return minutes.map { base + (it - base).IEEErem(DAY) }
    }

    /**
     * The days [with] something against those [without] it that ended on the same kind of day, were measured by the same source and lie at most [reach] days from
     * them. Null with fewer than [least] of the first that can be held against any, or than [leastWithout] of the others.
     */
    fun compare(scale: Scale, with: List<Point>, without: List<Point>, least: Int, leastWithout: Int, reach: Int): Compared? {
        if (with.size < least || without.size < leastWithout) return null
        if (scale.ofClock) (with + without).let { all -> all.zip(unrolled(all.map { it.value })) { p, minute -> p.value = minute } }
        fun around(p: Point) = without.filter { it.off == p.off && abs(it.day - p.day) <= reach && it.day != p.day && it.source == p.source }.takeIf { it.size >= MIN_AROUND }
        fun beside(points: List<Point>) = points.mapNotNull { p -> around(p)?.let { p to it } }
        val held = beside(with)
        if (held.size < least) return null
        val middle = trimmedMean(held.map { (p, _) -> p.value })
        val others = beside(without)
        var lengths = 0.0
        if (scale.byLength) {
            // How much of the stage an hour more brings, by the nights without it.
            val off = others.map { (p, o) -> p.length - o.sumOf { it.length } / o.size to p.value - o.sumOf { it.value } / o.size }
            val apart = off.sumOf { (x, _) -> x * x }
            if (apart > 0) {
                val slope = (off.sumOf { (x, y) -> x * y } / apart).coerceIn(0.0, 1.0)
                lengths = held.map { (p, o) -> p.length - o.sumOf { it.length } / o.size }.average().pow(2) / apart
                (with + without).forEach { it.value -= slope * it.length }
            }
        }
        val differences = held.map { (p, o) -> p.value - trimmedMean(o.map { it.value }) }
        val apart = trimmedMean(differences)
        // How far a day is from those around it, whose middle isn't quite known either.
        fun alone(off: Double, around: List<Point>) = off * sqrt(around.size / (around.size + 1.0))
        val near = held.flatMapTo(HashSet()) { (_, o) -> o.map { it.day } }
        val here = held.zip(differences) { (p, o), d -> p.day to alone(d - apart, o) }.toMap()
        val there = others.filter { (p, _) -> p.day in near }.associate { (p, o) -> p.day to alone(p.value - trimmedMean(o.map { it.value }), o) }
        val told = there.size - if (scale.byLength) 2 else 1
        if (told < 2) return null
        // Each side has a spread of its own (Welch): days with it may lie further apart than the others, and the many without it don't make up for that.
        val own = spread(scale, here.values, here.size - 1)
        val other = spread(scale, there.values, told)
        val pulls = sortedMapOf<Long, Double>()
        for ((p, o) in held) {
            pulls.merge(p.day, own / held.size, Double::plus)
            o.forEach { pulls.merge(it.day, -other / held.size / o.size, Double::plus) }
        }
        val slope = lengths * other * other
        val ours = own * own / held.size
        val theirs = pulls.values.filter { it < 0 }.sumOf { it * it } + slope
        // Pulling the outer tenths in takes one more from the side with few days.
        val free = (ours + theirs).pow(2) / (ours * ours / (here.size - 2) + theirs * theirs / told)
        // Days that go along with the one before them tell less than as many on their own, by all that they pull together more. Of something done every
        // other day they would tell more, but how much more goes by a guess, and that is left out.
        val alone = together(pulls, 0.0)
        val carried = maxOf(alone, together(pulls, carry(scale, here.mapValues { it.value / own } + there.mapValues { it.value / other })))
        return Compared(scale, middle, apart, WITHOUT_FIFTHS * sqrt(carried + slope), (free * alone / carried).coerceAtLeast(2.0), held.size)
    }

    private fun trimmedMean(values: List<Double>): Double = trimmedMean(values.toDoubleArray())

    /** How far apart days are, by what is [left] of each. As in [PersonalRange], the outer tenths are pulled in, so that a few odd ones don't hide the rest. */
    private fun spread(scale: Scale, left: Collection<Double>, free: Int): Double {
        val sorted = left.toDoubleArray().apply { sort() }
        val floor = quantile(sorted, 0.1)
        val ceiling = quantile(sorted, 0.9)
        val pulled = sorted.map { it.coerceIn(floor, ceiling) }
        val mean = pulled.average()
        return maxOf(scale.step, sqrt(pulled.sumOf { (it - mean) * (it - mean) } / free) / PULLED_IN_SD)
    }

    /**
     * How much of what sets a day apart the next one still has, by what is [left] of each, but no less than others' days have. It lasts longer in some
     * people, and some watches even their numbers out over days: such days look like many and tell what a few would.
     */
    private fun carry(scale: Scale, left: Map<Long, Double>): Double {
        val followed = left.mapNotNull { (day, off) -> left[day + 1]?.times(off) }
        val all = left.values.sumOf { it * it }
        // Nothing sets days apart that are all alike, such as the nights of who gives each the same mark.
        if (followed.size < MIN_FOLLOWED || all == 0.0) return scale.carry
        val share = followed.average() / all * left.size
        // Among few days it looks smaller than it is, by about this much.
        return (share + (1 + 3 * share) / followed.size).coerceIn(scale.carry, MOST_CARRY)
    }

    /** Wallace's way from Student's curve with few days to the normal one, of which [free] are left. */
    private fun shrink(free: Double): Double = (8 * free + 1) / (8 * free + 3)

    /** How far either way 95 in 100 lie, of what is usually off by [chance], as known from days of which [free] are left. */
    fun margin(chance: Double, free: Double): Double = chance * sqrt(free * (exp((MARGIN / shrink(free)).pow(2) / free) - 1))

    /** How far the sum of what each day pulls to its side usually is from none, squared, when a day has [carry] of what set the one before it apart. */
    fun together(pulls: Map<Long, Double>, carry: Double): Double {
        var carried = 0.0
        var sum = 0.0
        var last = 0L
        for ((day, pull) in pulls) {
            carried *= carry.pow((day - last).toDouble())
            sum += pull * (pull + 2 * carried)
            carried += pull
            last = day
        }
        return sum
    }

    /** The share of a normal curve further from its middle than [z] on either side. Abramowitz and Stegun 7.1.26. */
    private fun tails(z: Double): Double {
        val x = abs(z) / sqrt(2.0)
        val t = 1 / (1 + 0.3275911 * x)
        return t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429)))) * exp(-x * x)
    }
}
