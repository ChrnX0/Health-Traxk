package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.CARRY
import club.touchtech.openmemeband.protocol.discovery.TwoGroups.MIN_AROUND
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * What goes along with something done or lived through before a night, such as a late coffee or a workout: the nights with it against those without.
 *
 * Nights differ for many other reasons, and three of them are taken out. A night with it is held only against nights that ended on the same kind of day,
 * of work or off, for those are longer or shorter whatever one drinks. Only against nights at most [REACH_DAYS] days from it, so that what changed over
 * the months isn't put down to a habit that began lately. And its deep and REM sleep only against what nights as long have.
 *
 * What is left can still be luck, and a card holds many comparisons: of a hundred about nothing, luck alone brings five out. So they are looked at
 * together ([TwoGroups.limits]), and each has to be the surer the fewer stand out, for about one in twenty of all that is told not to be there.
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
     * What of a night is compared: the smallest spread believed and the smallest difference worth a word, both as in [NightMetric], and how much of what sets a
     * night apart the next one usually still has, so that four weeks of such nights tell as little as four real ones do. That last one was measured on 3,081
     * nights of 46 people, but for what the user notes, which nobody measured: docs/motor-de-descobertas.md.
     */
    public enum class Measure(internal val scale: Scale) {
        SLEEP_MINUTES(NightMetric.SLEEP_MINUTES, 0.15),

        /** Minutes, in nights as long. */
        DEEP(Scale(5.0, Noticeable(10.0), 0.05, byLength = true)),
        REM(Scale(5.0, Noticeable(10.0), 0.05, byLength = true)),

        /** Minutes. */
        AWAKE(Scale(5.0, Noticeable(10.0), 0.25)),

        /** The minute of the day one fell asleep. Later is higher, past midnight too. */
        BEDTIME(Scale(10.0, Noticeable(15.0), 0.3, ofClock = true)),

        /** Minutes between that and the middle one of its weeks and kind of day. Only [between] has it: some weeks are more even than others, and one night can't be. */
        BEDTIME_OFF(Scale(5.0, Noticeable(10.0), 0.2)),
        RESTING_HR(NightMetric.RESTING_HR, 0.45),
        HRV(NightMetric.HRV, 0.45),
        SPO2(NightMetric.SPO2, 0.3),

        /** What the user gave the night, from 1 to 5. */
        RATING(Scale(0.3, Noticeable(0.3), CARRY)),

        /** How the user felt in the morning, from 1 to 5. */
        ENERGY(Scale(0.3, Noticeable(0.3), CARRY)),
        ;

        constructor(metric: NightMetric, carry: Double) : this(Scale(metric.step, metric.noticeable, carry, metric))

        public val noticeable: Noticeable get() = scale.noticeable

        /** Whether only nights as long are held against each other: there is more of it in a long one. */
        public val byLength: Boolean get() = scale.byLength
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
        /** The smallest one worth a word, in the unit of [by]. */
        public val noticeable: Double get() = measure.noticeable.from(without)

        /** How large it is beside that one. */
        public val weight: Double get() = abs(by.value) / noticeable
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

    /** Nights without it that are needed. How far they lie apart counts too, so each of them is held against [MIN_AROUND] others. */
    public const val MIN_WITHOUT: Int = MIN_AROUND + 1

    /** The days of each of the two periods of [lately]. */
    public const val PERIOD_DAYS: Int = 28

    /** Nights that each of them needs, about a third. A few say little of four weeks. */
    public const val MIN_OF_PERIOD: Int = 10

    private const val NOTABLE_SHARE = 0.3

    /** Days that are needed to tell what is much, three for each third. */
    private const val MIN_OF_THIRDS = 9

    /** A day with fewer hours read than this says little of what there was in it. */
    private const val MIN_HOURS = 6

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
    public fun lately(nights: List<Night>, last: Long, unusual: Set<Long> = emptySet()): Found = between(nights, period(last), period(last - PERIOD_DAYS), unusual)

    private fun period(last: Long) = last - PERIOD_DAYS + 1..last

    /** The [Measure.BEDTIME_OFF] of each night that [lately] goes by, by the day it ended on: minutes from the middle bedtime of its four weeks and its kind of day. */
    public fun bedtimesOff(nights: List<Night>, last: Long, unusual: Set<Long> = emptySet()): Map<Long, Double> =
        listOf(period(last - PERIOD_DAYS), period(last)).flatMap { days -> withOffs(nights.filter { it.day in days && it.day !in unusual }) }
            .mapNotNull { night -> night.values[Measure.BEDTIME_OFF]?.let { night.day to it } }.toMap()

    /**
     * The nights of the days of [now] as those with it, and all of those of [before], some earlier ones, as those without. The [unusual] days count in neither.
     *
     * However far apart: what changed over the months between is what is asked for here.
     */
    public fun between(nights: List<Night>, now: LongRange, before: LongRange, unusual: Set<Long> = emptySet()): Found {
        val reach = (now.last - before.first).toInt()
        val ordinary = withThirds(nights.filter { it.day !in unusual && (it.day in now || it.day in before) }.sortedBy { it.day }, reach)
        fun those(days: LongRange) = withOffs(ordinary.filter { it.day in days })
        val earlier = those(before)
        val found = judged(listOf(Sides(those(now), earlier, least = MIN_OF_PERIOD, leastWithout = MIN_OF_PERIOD, reach = reach))).single()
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
        val compared = sides.map { s -> Measure.entries.filter { it !in s.same }.mapNotNull { measure -> compare(measure, s)?.let { measure to it } } }
        val limits = TwoGroups.limits(compared.map { by -> by.map { (_, it) -> it.byLuck } })
        return sides.zip(compared.zip(limits)) { s, (by, limit) ->
            val differences = by.map { (measure, it) -> it.told(limit).let { t -> Difference(measure, t.answer, t.with, t.without, t.by) } }
            Found(s.with.map { it.day }.asReversed(), s.around.map { it.day }.asReversed(), differences, others(s), s.amounts())
        }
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
            val times = TwoGroups.unrolled(kind.map { it.values.getValue(Measure.BEDTIME) })
            val middle = quantile(times.toDoubleArray().apply { sort() }, 0.5)
            // The middle of few lies closer to each of them than the one they come from.
            kind.zip(times) { night, time -> night.day to abs(time - middle) * sqrt(kind.size / (kind.size - 1.0)) }
        }.toMap()
        return nights.map { night -> offs[night.day]?.let { night.copy(values = night.values + (Measure.BEDTIME_OFF to it)) } ?: night }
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

    private fun compare(measure: Measure, sides: Sides): TwoGroups.Compared? =
        TwoGroups.compare(measure.scale, points(measure, sides.with), points(measure, sides.without), sides.least, sides.leastWithout, sides.reach)

    private fun points(measure: Measure, nights: List<Night>): List<TwoGroups.Point> = nights.mapNotNull { night ->
        val value = night.values[measure]?.let(measure.scale::scaled)?.takeIf { it.isFinite() } ?: return@mapNotNull null
        val length = if (measure.scale.byLength) night.values[Measure.SLEEP_MINUTES] ?: return@mapNotNull null else 0.0
        TwoGroups.Point(night.day, night.off, night.sources[measure], value, length)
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
}
