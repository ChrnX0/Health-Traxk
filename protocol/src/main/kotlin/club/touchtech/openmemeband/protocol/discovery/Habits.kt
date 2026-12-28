package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.CARRY
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.MARGIN
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.PULLED_IN_SD
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.WITHOUT_FIFTHS
import kotlin.math.IEEErem
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * What goes along with something done or lived through before a night, such as a late coffee or a workout: the nights with it against those without.
 *
 * Nights differ for many other reasons, and three of them are taken out. A night with it is held only against nights that ended on the same kind of day,
 * of work or off, for those are longer or shorter whatever one drinks. Only against nights at most [REACH_DAYS] days from it, so that what changed over
 * the months isn't put down to a habit that began lately. And its deep and REM sleep only against what nights as long have.
 *
 * What is left can still be luck, and a card holds many comparisons: of a hundred about nothing, luck alone brings five out. So they are looked at
 * together ([limits]), and each has to be the surer the fewer stand out, for about one in twenty of all that is told not to be there.
 *
 * It can't tell what made the difference: who drinks also goes to bed later ([Found.others]). That takes a draw, see [SelfTrial].
 *
 * Some weeks, or a month, are held against earlier ones in the same way ([lately], [between]), and so are the nights that turned out well against the
 * others ([byOutcome]).
 *
 * How it was chosen, on made-up lives: docs/motor-de-descobertas.md.
 */
public object Habits {
    /**
     * What of a night is compared. [step] is the smallest spread believed, [noticeable] the smallest difference worth a word, both as in [NightMetric].
     *
     * [carry] is how much of what sets a night apart the next one usually still has, so that four weeks of such nights tell as little as four real ones do.
     * Measured on 3,081 nights of 46 people, but for what the user notes, which nobody measured: docs/motor-de-descobertas.md.
     */
    public enum class Measure(internal val step: Double, public val noticeable: Double, internal val carry: Double, internal val metric: NightMetric? = null) {
        SLEEP_MINUTES(NightMetric.SLEEP_MINUTES, 0.15),

        /** Minutes, in nights as long. */
        DEEP(5.0, 10.0, 0.05),
        REM(5.0, 10.0, 0.05),

        /** Minutes. */
        AWAKE(5.0, 10.0, 0.25),

        /** The minute of the day one fell asleep. Later is higher, past midnight too. */
        BEDTIME(10.0, 15.0, 0.3),

        /** Minutes between that and the middle one of its weeks and kind of day. Only [between] has it: some weeks are more even than others, and one night can't be. */
        BEDTIME_OFF(5.0, 10.0, 0.2),
        RESTING_HR(NightMetric.RESTING_HR, 0.45),
        HRV(NightMetric.HRV, 0.45),
        SPO2(NightMetric.SPO2, 0.3),

        /** What the user gave the night, from 1 to 5. */
        RATING(0.3, 0.3, CARRY),

        /** How the user felt in the morning, from 1 to 5. */
        ENERGY(0.3, 0.3, CARRY),
        ;

        constructor(metric: NightMetric, carry: Double) : this(metric.step, metric.noticeable, carry, metric)

        internal fun scaled(value: Double): Double = metric?.scaled(value) ?: value
        internal fun unscaled(value: Double): Double = metric?.unscaled(value) ?: value
        internal val byLength: Boolean get() = this == DEEP || this == REM
    }

    /** A night by the [day] it ended on, as days since 1970. */
    public data class Night(
        val day: Long,
        /** Whether that day was without work or school. */
        val off: Boolean,
        /** What is known to have been before it, or not to have been. What isn't here nobody told. */
        val habits: Map<String, Boolean>,
        val values: Map<Measure, Double>,
        /** Who measured each of [values]. Numbers from different sources are never held against each other. */
        val sources: Map<Measure, String?> = emptyMap(),
        /** Of what there is always some of ([thirds]), what it had neither much nor little of. */
        val between: Set<String> = emptySet(),
        /** How much of that it had. */
        val amounts: Map<String, Double> = emptyMap(),
    )

    /** What a habit is, but for what nights it was before. */
    public data class Kind(
        /** It marks its day as unusual itself, as an illness does. */
        val marks: Boolean = false,
        /** Nobody has to write it down. */
        val automatic: Boolean = false,
        /** What of a night is part of what it is. */
        val same: Set<Measure> = emptySet(),
    )

    /** How much there was of something before a night, such as steps. The [day] is the one the night ended on, and [off] whether that was a day off. */
    public data class Amount(val day: Long, val off: Boolean, val value: Double)

    public enum class Answer {
        /** More, or later, with it. */
        HIGHER,

        /** Less, or earlier, with it. */
        LOWER,

        /** Whatever the difference is, it is smaller than [Measure.noticeable]. */
        ALIKE,

        /** The nights there are can't tell. */
        UNKNOWN,
    }

    /** [with] is the middle of the nights with it, [without] what the same nights would be without it, and [by] the first less the second, from so many nights with it. */
    public data class Difference(val measure: Measure, val answer: Answer, val with: Double, val without: Double, val by: Estimate) {
        /** How large it is beside the smallest one worth a word. */
        public val weight: Double get() = abs(by.value) / measure.noticeable
    }

    /** Another habit that the nights with it have more or less often than those held against them: shares of each, 0 to 1. */
    public data class Other(val habit: String, val with: Double, val without: Double)

    public data class Found(
        /** The nights with it, by the day they ended on, newest first. */
        val with: List<Long>,
        /** The nights without it that can be held against one of them. */
        val without: List<Long>,
        /** One for each measure that enough nights have. */
        val differences: List<Difference>,
        /** The furthest apart first. Any of them could be what made the difference. */
        val others: List<Other>,
        /** How much the nights with it had on average, and those without, of what there is always some of. */
        val amounts: Pair<Double, Double>? = null,
    ) {
        /** What goes along with it, the largest difference first. */
        public val told: List<Difference> = differences.filter { it.answer == Answer.HIGHER || it.answer == Answer.LOWER }.sortedByDescending { it.weight }

        /** That of the largest of them. */
        public val weight: Double get() = told.firstOrNull()?.weight ?: 0.0
    }

    /** Nights with it that are needed to tell anything of it. */
    public const val MIN_NIGHTS: Int = 5

    /** How far apart two nights can be held against each other: as far back as anything counts as usual. */
    public const val REACH_DAYS: Int = PersonalRange.WINDOW_DAYS

    /** Days back worth looking at. A habit of the years before says little of this body. */
    public const val WINDOW_DAYS: Int = 365

    /** Nights without it that a night needs around it to be held against them. */
    private const val MIN_AROUND = 3

    /** Nights without it that are needed. How far they lie apart counts too, so each of them is held against [MIN_AROUND] others. */
    public const val MIN_WITHOUT: Int = MIN_AROUND + 1

    /** The days of each of the two periods of [lately]. */
    public const val PERIOD_DAYS: Int = 28

    /** Nights that each of them needs, about a third. A few say little of four weeks. */
    public const val MIN_OF_PERIOD: Int = 10

    /** How much of what is told may not be there. */
    private const val FALSE_SHARE = 0.05
    private const val NOTABLE_SHARE = 0.3

    /** Days that are needed to tell what is much, three for each third. */
    private const val MIN_OF_THIRDS = 9

    /** A day with fewer hours read than this says little of what there was in it. */
    private const val MIN_HOURS = 6

    /** Nights followed by the next one that are needed to see how much of a night the next one has. */
    private const val MIN_FOLLOWED = 15
    private const val MOST_CARRY = 0.95
    private const val DAY = 24 * 60.0

    /**
     * One for each habit that any of the [nights] tells of. The [unusual] days, by the day a night ended on, count neither with nor without it, but for a
     * habit that marks a day as unusual itself, such as an illness.
     *
     * What is known without anybody writing it down is judged apart from the rest: there is much of it, and it would make harder to tell what somebody
     * took the trouble to write down.
     */
    public fun of(nights: List<Night>, unusual: Set<Long> = emptySet(), kinds: Map<String, Kind> = emptyMap()): Map<String, Found> {
        val all = nights.sortedBy { it.day }
        return all.flatMapTo(HashSet()) { it.habits.keys }.groupBy { kinds[it]?.automatic == true }.values.flatMap { habits ->
            habits.zip(judged(habits.map { habit ->
                val kind = kinds[habit] ?: Kind()
                val told = all.filter { habit in it.habits && (it.day !in unusual || kind.marks && it.habits.getValue(habit)) }
                Sides(told.filter { it.habits.getValue(habit) }, told.filter { !it.habits.getValue(habit) }, habit, kind.same)
            }))
        }.toMap().toSortedMap()
    }

    /**
     * Of what there is always some of, such as steps, whether each of the [days] had much of it (true), little (false) or neither (null): the highest and
     * the lowest third of the days of its kind around it. The [unusual] ones don't say what is much. A day with fewer than [MIN_OF_THIRDS] around it, itself
     * among them, isn't there.
     *
     * The middle third is left out because its days are too alike to tell apart: with them, more nights would say less.
     */
    public fun thirds(days: List<Amount>, unusual: Set<Long> = emptySet()): Map<Long, Boolean?> = thirds(days, unusual, REACH_DAYS)

    private fun thirds(days: List<Amount>, unusual: Set<Long>, reach: Int): Map<Long, Boolean?> = buildMap {
        val usual = days.filter { it.day !in unusual }
        for (day in days) {
            val near = usual.filter { it.off == day.off && abs(it.day - day.day) <= reach }.map { it.value }.toDoubleArray().apply { sort() }
            if (near.size < MIN_OF_THIRDS) continue
            val low = quantile(near, 1 / 3.0)
            val high = quantile(near, 2 / 3.0)
            put(day.day, if (low < high && day.value >= high) true else if (low < high && day.value <= low) false else null)
        }
    }

    /**
     * How much of something that is read all day long each day had, beside what is common at those hours, by the hours of the clock read on it and how much there
     * was in each: the evenings of one day can't be held against the mornings of another as they are. A day with fewer than [MIN_HOURS] isn't there.
     */
    public fun besideTheHour(days: Map<Long, List<Pair<Int, Double>>>): Map<Long, Double> {
        val read = days.filterValues { it.size >= MIN_HOURS }
        val common = read.values.flatten().groupBy({ it.first }, { it.second }).mapValues { it.value.average() }
        return read.mapValues { (_, hours) -> hours.map { (hour, much) -> much - common.getValue(hour) }.average() }
    }

    /** The nights of the [PERIOD_DAYS] up to [last] against those of as many days before. */
    public fun lately(nights: List<Night>, last: Long, unusual: Set<Long> = emptySet()): Found =
        between(nights, last - PERIOD_DAYS + 1..last, last - 2 * PERIOD_DAYS + 1..last - PERIOD_DAYS, unusual)

    /**
     * The nights of the days of [now] as those with it, and all of those of [before], some earlier ones, as those without. The [unusual] days count in neither.
     *
     * However far apart: what changed over the months between is what is asked for here.
     */
    public fun between(nights: List<Night>, now: LongRange, before: LongRange, unusual: Set<Long> = emptySet()): Found {
        val reach = (now.last - before.first).toInt()
        val ordinary = withThirds(nights.filter { it.day !in unusual && (it.day in now || it.day in before) }.sortedBy { it.day }, reach)
        fun period(days: LongRange) = withOffs(ordinary.filter { it.day in days })
        val earlier = period(before)
        val found = judged(listOf(Sides(period(now), earlier, least = MIN_OF_PERIOD, leastWithout = MIN_OF_PERIOD, reach = reach))).single()
        return found.copy(without = earlier.map { it.day }.asReversed())
    }

    /**
     * The nights that turned out one way as those with it, and those that turned out the other way as those without, by what [outcome] says of each: true,
     * false, or null for one that counts in neither, as the [unusual] days don't either. What of a night is part of how it turned out goes in [same].
     *
     * It isn't one more of the habits of [of], for it comes after the night and goes along with much of it: among them it would let others tell what isn't there.
     */
    public fun byOutcome(nights: List<Night>, unusual: Set<Long> = emptySet(), same: Set<Measure> = emptySet(), outcome: (Night) -> Boolean?): Found {
        val turned = nights.filter { it.day !in unusual }.sortedBy { it.day }.groupBy(outcome)
        return judged(listOf(Sides(turned[true].orEmpty(), turned[false].orEmpty(), same = same))).single()
    }

    /** What each of the [sides] tells, when all that is compared on one card is looked at together. */
    private fun judged(sides: List<Sides>): List<Found> {
        val compared = sides.map { s -> Measure.entries.filter { it !in s.same }.mapNotNull { compare(it, s) } }
        val limits = limits(compared.map { by -> by.map { it.byLuck } })
        return sides.zip(compared.zip(limits)) { s, (by, limit) ->
            Found(s.with.map { it.day }.asReversed(), s.around.map { it.day }.asReversed(), by.map { it.told(limit) }, others(s), s.amounts())
        }
    }

    /**
     * How sure the numbers of each habit have to be, going by how often luck alone brings each of them: [byLuck], one list for each habit.
     *
     * Each habit is first looked at as a whole (Simes 1986, Biometrika 73:751), and then its numbers, the more strictly the fewer habits stand out. So about
     * one in twenty of what is told is luck in each of them, and not only in all of them together (Benjamini and Bogomolov 2014, J R Stat Soc B 76:297). In
     * one heap, a habit that changes every number of the night would let the others tell what isn't there.
     */
    internal fun limits(byLuck: List<List<Double>>): List<Double> {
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

    /**
     * The [nights] with what was much or little ([thirds]) told by all of them together. Beside the weeks around each, a month of twice the steps has as many
     * days with few of them as any other.
     */
    private fun withThirds(nights: List<Night>, reach: Int): List<Night> {
        val much = nights.flatMapTo(HashSet()) { it.amounts.keys }.associateWith { habit ->
            thirds(nights.mapNotNull { night -> night.amounts[habit]?.let { Amount(night.day, night.off, it) } }, emptySet(), reach)
        }
        // Neither much nor little isn't much.
        return nights.map { night ->
            night.copy(habits = night.habits - much.keys + much.filterValues { night.day in it }.mapValues { it.value[night.day] == true }, between = emptySet())
        }
    }

    /** The [nights] with [Measure.BEDTIME_OFF], where there are enough of a kind. */
    private fun withOffs(nights: List<Night>): List<Night> {
        val offs = nights.filter { Measure.BEDTIME in it.values }.groupBy { it.off }.values.filter { it.size >= MIN_AROUND }.flatMap { kind ->
            val times = unrolled(kind.map { it.values.getValue(Measure.BEDTIME) })
            val middle = quantile(times.toDoubleArray().apply { sort() }, 0.5)
            // The middle of few lies closer to each of them than the one they come from.
            kind.zip(times) { night, time -> night.day to abs(time - middle) * sqrt(kind.size / (kind.size - 1.0)) }
        }.toMap()
        return nights.map { night -> offs[night.day]?.let { night.copy(values = night.values + (Measure.BEDTIME_OFF to it)) } ?: night }
    }

    /** Clock times go round at midnight: these [minutes] are told from the one closest to all the others. */
    private fun unrolled(minutes: List<Double>): List<Double> {
        val base = minutes.minBy { m -> minutes.sumOf { abs((it - m).IEEErem(DAY)) } }
        return minutes.map { base + (it - base).IEEErem(DAY) }
    }

    /** The nights [with] something and those [without] it that lie at most [reach] days from one of them, and how many are needed to tell anything. */
    private class Sides(
        val with: List<Night>, val without: List<Night>, val habit: String? = null, val same: Set<Measure> = emptySet(),
        val least: Int = MIN_NIGHTS, val leastWithout: Int = MIN_WITHOUT, val reach: Int = REACH_DAYS,
    ) {
        fun near(one: Night, other: Night): Boolean = one.off == other.off && abs(one.day - other.day) <= reach
        val around: List<Night> = without.filter { o -> with.any { near(it, o) } }

        fun amounts(): Pair<Double, Double>? {
            fun average(nights: List<Night>) = nights.mapNotNull { it.amounts[habit] }.takeIf { it.isNotEmpty() }?.average()
            return average(with)?.let { much -> average(around)?.let { little -> much to little } }
        }
    }

    private class Point(val night: Night, val source: String?, var value: Double, val length: Double)

    private class Compared(val measure: Measure, val with: Double, val apart: Double, val chance: Double, val free: Double, val nights: Int) {
        /** Wallace's way from Student's curve with few nights to the normal one. */
        private val shrink = (8 * free + 1.0) / (8 * free + 3)

        /** How often luck alone brings nights so far apart. */
        val byLuck: Double = (apart / chance).let { t -> tails(shrink * sqrt(free * ln(1 + t * t / free))) }

        fun told(limit: Double): Difference {
            // The same way back, so that the margin leaves out "nothing" when luck does.
            val margin = chance * sqrt(free * (exp((MARGIN / shrink).pow(2) / free) - 1))
            val middle = measure.unscaled(with)
            fun by(apart: Double) = middle - measure.unscaled(with - apart)
            val by = Estimate(by(apart), by(apart - margin), by(apart + margin), nights)
            val answer = when {
                by.low > -measure.noticeable && by.high < measure.noticeable -> Answer.ALIKE
                byLuck > limit || abs(by.value) < measure.noticeable -> Answer.UNKNOWN
                by.value > 0 -> Answer.HIGHER
                else -> Answer.LOWER
            }
            val without = middle - by.value
            return if (measure == Measure.BEDTIME) Difference(measure, answer, middle.mod(DAY), without.mod(DAY), by) else Difference(measure, answer, middle, without, by)
        }
    }

    private fun compare(measure: Measure, sides: Sides): Compared? {
        val with = points(measure, sides.with)
        val without = points(measure, sides.without)
        if (with.size < sides.least || without.size < sides.leastWithout) return null
        if (measure == Measure.BEDTIME) (with + without).let { all -> all.zip(unrolled(all.map { it.value })) { p, minute -> p.value = minute } }
        fun around(p: Point) = without.filter { sides.near(it.night, p.night) && it.night.day != p.night.day && it.source == p.source }.takeIf { it.size >= MIN_AROUND }
        fun beside(points: List<Point>) = points.mapNotNull { p -> around(p)?.let { p to it } }
        val held = beside(with)
        if (held.size < sides.least) return null
        val middle = trimmedMean(held.map { (p, _) -> p.value })
        val others = beside(without)
        var lengths = 0.0
        if (measure.byLength) {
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
        // How far a night is from those around it, whose middle isn't quite known either.
        fun alone(off: Double, around: List<Point>) = off * sqrt(around.size / (around.size + 1.0))
        val near = held.flatMapTo(HashSet()) { (_, o) -> o.map { it.night.day } }
        val here = held.zip(differences) { (p, o), d -> p.night.day to alone(d - apart, o) }.toMap()
        val there = others.filter { (p, _) -> p.night.day in near }.associate { (p, o) -> p.night.day to alone(p.value - trimmedMean(o.map { it.value }), o) }
        val told = there.size - if (measure.byLength) 2 else 1
        if (told < 2) return null
        // Each side has a spread of its own (Welch): nights with it may lie further apart than the others, and the many without it don't make up for that.
        val own = spread(measure, here.values, here.size - 1)
        val other = spread(measure, there.values, told)
        val pulls = sortedMapOf<Long, Double>()
        for ((p, o) in held) {
            pulls.merge(p.night.day, own / held.size, Double::plus)
            o.forEach { pulls.merge(it.night.day, -other / held.size / o.size, Double::plus) }
        }
        val slope = lengths * other * other
        val ours = own * own / held.size
        val theirs = pulls.values.filter { it < 0 }.sumOf { it * it } + slope
        // Pulling the outer tenths in takes one more from the side with few nights.
        val free = (ours + theirs).pow(2) / (ours * ours / (here.size - 2) + theirs * theirs / told)
        // Nights that go along with the one before them tell less than as many on their own, by all that they pull together more. Of something done every
        // other day they would tell more, but how much more goes by a guess, and that is left out.
        val alone = together(pulls, 0.0)
        val carried = maxOf(alone, together(pulls, carry(measure, here.mapValues { it.value / own } + there.mapValues { it.value / other })))
        return Compared(measure, middle, apart, WITHOUT_FIFTHS * sqrt(carried + slope), (free * alone / carried).coerceAtLeast(2.0), held.size)
    }

    private fun points(measure: Measure, nights: List<Night>): List<Point> = nights.mapNotNull { night ->
        val value = night.values[measure]?.let(measure::scaled)?.takeIf { it.isFinite() } ?: return@mapNotNull null
        val length = if (measure.byLength) night.values[Measure.SLEEP_MINUTES] ?: return@mapNotNull null else 0.0
        Point(night, night.sources[measure], value, length)
    }

    private fun trimmedMean(values: List<Double>): Double = trimmedMean(values.toDoubleArray())

    /** How far apart nights are, by what is [left] of each. As in [PersonalRange], the outer tenths are pulled in, so that a few odd ones don't hide the rest. */
    private fun spread(measure: Measure, left: Collection<Double>, free: Int): Double {
        val sorted = left.toDoubleArray().apply { sort() }
        val floor = quantile(sorted, 0.1)
        val ceiling = quantile(sorted, 0.9)
        val pulled = sorted.map { it.coerceIn(floor, ceiling) }
        val mean = pulled.average()
        return maxOf(measure.step, sqrt(pulled.sumOf { (it - mean) * (it - mean) } / free) / PULLED_IN_SD)
    }

    /**
     * How much of what sets a night apart the next one still has, by what is [left] of each, but no less than others' nights have. It lasts longer in some
     * people, and some watches even their numbers out over days: such nights look like many and tell what a few would.
     */
    private fun carry(measure: Measure, left: Map<Long, Double>): Double {
        val followed = left.mapNotNull { (day, off) -> left[day + 1]?.times(off) }
        val all = left.values.sumOf { it * it }
        // Nothing sets nights apart that are all alike, such as those of who gives each the same mark.
        if (followed.size < MIN_FOLLOWED || all == 0.0) return measure.carry
        val share = followed.average() / all * left.size
        // Among few nights it looks smaller than it is, by about this much.
        return (share + (1 + 3 * share) / followed.size).coerceIn(measure.carry, MOST_CARRY)
    }

    /** How far the sum of what each night pulls to its side usually is from none, squared, when a night has [carry] of what set the one before it apart. */
    private fun together(pulls: Map<Long, Double>, carry: Double): Double {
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

    private fun others(sides: Sides): List<Other> {
        val held = sides.with.map { w -> w to sides.without.filter { sides.near(w, it) } }
        // Neither much nor little isn't much.
        fun Night.has(habit: String): Boolean? = habits[habit] ?: if (habit in between) false else null
        return sides.with.flatMapTo(sortedSetOf()) { it.habits.keys + it.between }.filter { it != sides.habit }.mapNotNull { other ->
            val both = held.mapNotNull { (w, around) ->
                val told = around.mapNotNull { it.has(other) }.takeIf { it.size >= MIN_AROUND }
                w.has(other)?.let { has -> told?.let { has to it.count { with -> with }.toDouble() / it.size } }
            }
            if (both.size < sides.least) null else Other(other, both.count { it.first }.toDouble() / both.size, both.map { it.second }.average())
        }.filter { abs(it.with - it.without) >= NOTABLE_SHARE }.sortedByDescending { abs(it.with - it.without) }
    }

    /** The share of a normal curve further from its middle than [z] on either side. Abramowitz and Stegun 7.1.26. */
    private fun tails(z: Double): Double {
        val x = abs(z) / sqrt(2.0)
        val t = 1 / (1 + 0.3275911 * x)
        return t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429)))) * exp(-x * x)
    }
}
