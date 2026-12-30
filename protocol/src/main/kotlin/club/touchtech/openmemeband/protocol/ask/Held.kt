package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Luck
import club.touchtech.openmemeband.protocol.discovery.Scale
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.NumberKind
import kotlin.math.IEEErem
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Holds some days of a number against others. Two averages always differ: whether that is more than such days differ anyway is said by the one account that
 * the discoveries and the four weeks go by ([TwoGroups]).
 */
internal class Held(private val history: History) {
    private val data = history.data

    /** Two sets of days beside each other, before anybody says how sure it has to be. A pressure is two numbers, and each of them says something by itself. */
    class Beside(val one: List<Day>, val other: List<Day>, private val numbers: List<TwoGroups.Compared?>) {
        /** How often luck alone brings such days so far apart, for each number. None where there are too few of either. */
        val byLuck: List<Double> get() = numbers.mapNotNull { it?.byLuck }

        /** What each number says when luck may bring it [limit] times in all. Null where there are too few days of either. */
        fun told(limit: Double): List<TwoGroups.Told>? = numbers.map { it?.told(limit) ?: return null }

        /** The same of a pair that was looked at alone, for one question that somebody asked. */
        fun told(): List<TwoGroups.Told>? = told(TwoGroups.limits(listOf(byLuck)).single())
    }

    /**
     * The days of [one] beside those of [other] that lie [reach] days from them at most, as nights with a habit are beside those without. [alike] says whether days
     * of work only count against days of work. There have to be [least] of the first, and [leastOther] of the others.
     */
    fun beside(track: Track, one: List<Day>, other: List<Day>, least: Int, leastOther: Int, reach: Int, alike: Boolean = true): Beside {
        val all = one + other
        fun compared(number: NumberKind, value: (Day) -> Double): TwoGroups.Compared? {
            val scale = scale(track, number, all.map(value)) ?: return null
            val lengths = if (scale.byLength && all.isNotEmpty()) history.number("sleep").days(all.minOf { it.day }, all.maxOf { it.day }).associate { it.day to it.value } else emptyMap()
            fun points(days: List<Day>) = days.filter { it.day !in data.unusual }.mapNotNull { day ->
                val scaled = scale.scaled(value(day)).takeIf { it.isFinite() } ?: return@mapNotNull null
                val length = if (scale.byLength) lengths[day.day] ?: return@mapNotNull null else 0.0
                TwoGroups.Point(day.day, alike && data.calendar.works(day.day) == false, day.source, scaled, length)
            }
            return TwoGroups.compare(scale, points(one), points(other), least, leastOther, reach)
        }
        val lower = if (all.isNotEmpty() && all.all { it.lower != null }) listOf(compared(HealthNumbers.DIASTOLIC) { it.lower!! }) else emptyList()
        return Beside(one, other, listOf(compared(track.number) { it.value }) + lower)
    }

    /**
     * The days that both [one] and [other] have, each beside itself: the morning beside the rest of the same day. What sets a whole day apart is in both and falls
     * out. Where they have fewer than [least] of these, the days that only one of them has are held against each other.
     */
    fun paired(track: Track, one: List<Day>, other: List<Day>, least: Int, leastOther: Int, reach: Int): Beside {
        val there = other.associateBy { it.day }
        val pairs = one.mapNotNull { day -> there[day.day]?.let { day to it } }
        if (pairs.size < least) {
            val both = pairs.mapTo(HashSet()) { it.first.day }
            return beside(track, one.filter { it.day !in both }, other.filter { it.day !in both }, least, leastOther, reach)
        }
        val counted = pairs.filter { (day, beside) -> day.day !in data.unusual && day.source == beside.source }
        fun compared(number: NumberKind, value: (Day) -> Double): TwoGroups.Compared? {
            val scale = scale(track, number, (one + other).map(value))?.takeIf { counted.size >= least } ?: return null
            val apart = counted.map { (day, beside) -> value(day) - value(beside) }
            val middle = apart.average()
            val spread = maxOf(scale.step, sqrt(apart.sumOf { (it - middle).pow(2) } / (apart.size - 1)))
            val chance = spread * sqrt(TwoGroups.together(counted.associate { (day, _) -> day.day to 1.0 / counted.size }, scale.carry))
            return TwoGroups.Compared(scale, counted.map { (day, _) -> value(day) }.average(), middle, Luck(chance, counted.size - 1.0), counted.size)
        }
        val lower = if (pairs.all { (day, beside) -> day.lower != null && beside.lower != null }) listOf(compared(HealthNumbers.DIASTOLIC) { it.lower!! }) else emptyList()
        return Beside(one, other, listOf(compared(track.number) { it.value }) + lower)
    }

    private fun scale(track: Track, number: NumberKind, values: List<Double>): Scale? {
        MEASURES[track.key]?.let { return it.scale }
        val noticeable = number.noticeable ?: DayNumbers.worth(values) ?: return null
        val least = DayNumbers.least(noticeable, values) ?: return null
        return Scale(least / 2, noticeable, number.carry, ofClock = track.kind.clock)
    }

    /** The smallest difference of the numbers of [days] that is worth a word. */
    fun noticeable(track: Track, days: List<Day>): Double? {
        val values = days.map { it.value }
        val scale = scale(track, track.number, values) ?: return null
        return DayNumbers.least(scale.noticeable, values)
    }

    /** How much more [one] is than [other], as whoever takes the one from the other on the page gets it. */
    fun by(track: Track, one: Amount?, other: Amount?): Amount? {
        if (one == null || other == null) return null
        fun apart(one: Double, other: Double): Double {
            // What isn't there on every day is told by the week.
            val times = if (track.none) WEEK else 1.0
            val by = (track.written(one * times) - track.written(other * times)) / times
            return if (track.kind.clock) by.IEEErem(Track.DAY_MINUTES) else by
        }
        return Amount(apart(one.value, other.value), if (one.lower != null && other.lower != null) apart(one.lower, other.lower) else null)
    }

    /** What [beside] says of the difference [by] that the page shows, with [told] being what its numbers say. */
    fun answer(beside: Beside, by: Amount?, told: List<TwoGroups.Told>?): Habits.Answer = same(beside.one, beside.other) ?: joined(told.orEmpty().map { it.answer }, by)

    /** Days that are all the same number, on both sides, tell so without any account. */
    private fun same(one: List<Day>, other: List<Day>): Habits.Answer? =
        Habits.Answer.ALIKE.takeIf { one.size >= LEAST && other.size >= LEAST && (one + other).map { it.amount }.distinct().size == 1 }

    /** What the [answers] for each number of a difference [by] say together: a pressure is higher when one of its two numbers is and none is lower. */
    fun joined(answers: List<Habits.Answer>, by: Amount?): Habits.Answer {
        val all = answers.zip(listOf(by?.value, by?.lower)) { answer, shown -> sure(answer, shown) }.toSet()
        return all.singleOrNull() ?: (all - Habits.Answer.ALIKE - Habits.Answer.UNKNOWN).singleOrNull() ?: Habits.Answer.UNKNOWN
    }

    /** What [answer] is worth beside the difference that the page [shown]: where the two go different ways nobody can tell. */
    private fun sure(answer: Habits.Answer, shown: Double?): Habits.Answer = when (answer) {
        Habits.Answer.HIGHER -> if (shown != null && shown <= 0) Habits.Answer.UNKNOWN else answer
        Habits.Answer.LOWER -> if (shown != null && shown >= 0) Habits.Answer.UNKNOWN else answer
        else -> answer
    }

    /** Whether all of [one] were measured by other devices than all of [other]. */
    fun apart(one: List<Day>, other: List<Day>): Boolean = one.isNotEmpty() && other.isNotEmpty() && one.none { day -> other.any { it.source == day.source } }

    companion object {
        /** Numbers of a night that the discoveries look at. */
        val MEASURES: Map<String?, Habits.Measure> = Habits.Measure.entries.associateBy { HealthNumbers.of(it).key }

        /** Days that each side needs for more than its average. */
        const val LEAST = 4
        private const val WEEK = 7.0
    }
}
