package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.CARRY
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.MARGIN
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.MIN_NIGHTS
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.WIDER_WITH_FEW
import kotlin.math.IEEErem
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What changed in the routine over a month or a quarter, next to how much of it was recorded (idea 106).
 * Compares a period with the one just before it, and only when both hold enough days to say so. Two averages are never quite the
 * same: what the days themselves explain ([chance]) is no change.
 */
public object MonthlyPatterns {
    /** One day; a null field had no data. [bedtime] and [wake] are local minutes of the day (0..1439). */
    public data class Day(
        /** Which day this is (days since 1970), so a change can point back to it. */
        val date: Long,
        /** Without work or school, whatever weekday it is ([WorkCalendar.works]). */
        val off: Boolean,
        /** Still under way: its steps aren't all there, and what it hasn't yet isn't missing. */
        val open: Boolean = false,
        val steps: Int? = null,
        val sleepMinutes: Int? = null,
        val bedtime: Int? = null,
        val wake: Int? = null,
        val restingHr: Int? = null,
    )

    /** One day behind a typical value. */
    public data class Sample(val date: Long, val value: Int)

    public enum class Kind { STEPS, SLEEP, BEDTIME, WAKE, RESTING_HR }

    /** Days of the period with data of one kind. */
    public data class Coverage(val kind: Kind, val days: Int, val of: Int)

    /** [before] and [now] are typical values; [delta] is signed and, for clock times, the short way round midnight. */
    public data class Change(
        val kind: Kind,
        val before: Int,
        val now: Int,
        val delta: Int,
        /** Exactly the days each value came from (idea 045). */
        val beforeDays: List<Sample> = emptyList(),
        val nowDays: List<Sample> = emptyList(),
    )

    public data class Result(
        val coverage: List<Coverage>,
        /** Only differences past [noticeable] and past [chance], largest relative to the first one first. */
        val changes: List<Change>,
        /** Kinds that both periods cover well enough to compare. */
        val compared: Set<Kind>,
        /** The days off against the others within the period, by the same rule. */
        val off: List<Change>,
    )

    /** Below a third of the days, or a whole week of them, a typical value says little about the period. */
    private const val MIN_SHARE = 1 / 3.0
    private const val MIN_OF_A_KIND = 3
    private const val DAY = 24 * 60.0

    /** The [unusual] days are those the user marked as out of the ordinary, by the date of [Day]. */
    public fun of(current: List<Day>, previous: List<Day>, unusual: Set<Long> = emptySet()): Result {
        /** The days that say what is usual, by the rule of everything that does ([PersonalRange.ordinaryDays]). */
        fun List<Day>.ordinary() = PersonalRange.ordinaryDays(mapTo(HashSet()) { it.date }, unusual).let { days -> filter { it.date in days } }
        val before = previous.ordinary()
        val coverage = Kind.entries.map { k -> Coverage(k, current.count { it.value(k) != null }, current.count { !it.open || it.value(k) != null }) }
        fun covered(days: List<Day>, k: Kind) = days.count { it.value(k) != null } >= maxOf(MIN_NIGHTS.toDouble(), days.size * MIN_SHARE)
        val compared = Kind.entries.filter { covered(current, it) && covered(before, it) }.toSet()
        val (off, others) = current.ordinary().partition { it.off }
        fun enough(days: List<Day>, k: Kind) = days.count { it.value(k) != null } >= MIN_OF_A_KIND
        return Result(
            coverage = coverage,
            changes = compared.mapNotNull { change(it, before, current) }.sortedByDescending(::weight),
            compared = compared,
            off = Kind.entries.filter { enough(off, it) && enough(others, it) }.mapNotNull { change(it, others, off) }.sortedByDescending(::weight),
        )
    }

    /** The smallest difference worth a line, however sure it is. */
    public fun noticeable(kind: Kind, before: Int): Int = when (kind) {
        Kind.STEPS -> maxOf(500, (before * 0.1).roundToInt())
        Kind.SLEEP, Kind.BEDTIME, Kind.WAKE -> 15
        Kind.RESTING_HR -> 2
    }

    private fun weight(c: Change) = abs(c.delta).toDouble() / noticeable(c.kind, c.before)

    private fun change(kind: Kind, earlier: List<Day>, later: List<Day>): Change? {
        val from = earlier.filter { it.value(kind) != null }
        val to = later.filter { it.value(kind) != null }
        val before = kind.written(typical(kind, from))
        val now = kind.written(typical(kind, to))
        val delta = kind.way((now - before).toDouble()).roundToInt()
        // Each day against the earlier ones of its own kind, where there are enough of them: more days off than before are no new routine.
        val kinds = to.groupBy { it.off }.map { (off, days) -> from.filter { it.off == off } to days }.takeIf { p -> p.all { it.first.size >= MIN_OF_A_KIND } }
        var apart = 0.0
        val pulls = sortedMapOf<Long, Double>()
        for ((then, since) in kinds ?: listOf(from to to)) {
            val share = since.size.toDouble() / to.size
            apart += share * kind.way(typical(kind, since) - typical(kind, then))
            // Days of one kind vary alike before and since; those off and the others need not.
            val (one, other) = if (kinds != null) spread(kind, then, since).let { it to it } else spread(kind, then) to spread(kind, since)
            then.forEach { pulls[it.date] = -share * one / then.size }
            since.forEach { pulls[it.date] = share * other / since.size }
        }
        return Change(kind, before, now, delta, samples(kind, from), samples(kind, to))
            .takeIf { abs(delta) >= noticeable(kind, before) && delta * apart > 0 && abs(apart) >= MARGIN * chance(pulls) }
    }

    /** How far the sum of what each day pulls to its side usually is from none, when a day goes along with the one before it. */
    private fun chance(pulls: Map<Long, Double>): Double {
        var carried = 0.0
        var sum = 0.0
        var last = 0L
        for ((date, pull) in pulls) {
            carried *= CARRY.pow((date - last).toDouble())
            sum += pull * (pull + 2 * carried)
            carried += pull
            last = date
        }
        return sqrt(sum)
    }

    /** How far a day usually is from the average of its own one of the [groups]. */
    private fun spread(kind: Kind, vararg groups: List<Day>): Double {
        val others = groups.sumOf { it.size - 1 }
        val squares = groups.sumOf { days -> typical(kind, days).let { middle -> days.sumOf { kind.way(it.value(kind)!! - middle).pow(2) } } }
        return sqrt(squares / others) * (1 + WIDER_WITH_FEW / others)
    }

    private fun samples(kind: Kind, days: List<Day>): List<Sample> = days.mapNotNull { d -> d.value(kind)?.let { Sample(d.date, it) } }

    private val Kind.isClock get() = this == Kind.BEDTIME || this == Kind.WAKE

    /** A difference between two values; between two clock times, the short way round midnight. */
    private fun Kind.way(difference: Double): Double = if (isClock) difference.IEEErem(DAY) else difference

    private fun Kind.written(average: Double): Int = average.roundToInt().let { if (isClock) Math.floorMod(it, DAY.toInt()) else it }

    /** The mean; for clock times around one of them, so 23:50 and 00:10 average to midnight, which may be told as 24:00 here. */
    private fun typical(kind: Kind, days: List<Day>): Double {
        val values = days.mapNotNull { it.value(kind) }
        // The value closest to all the others: a single odd night can't be the reference.
        val base = if (kind.isClock) values.minBy { v -> values.sumOf { abs(kind.way((it - v).toDouble())) } } else 0
        return base + values.map { kind.way((it - base).toDouble()) }.average()
    }

    private fun Day.value(kind: Kind): Int? = when (kind) {
        Kind.STEPS -> steps.takeUnless { open }
        Kind.SLEEP -> sleepMinutes
        Kind.BEDTIME -> bedtime
        Kind.WAKE -> wake
        Kind.RESTING_HR -> restingHr
    }

    /**
     * One average per seven days, first day first; a week with no data stays null. [open] is the index of today in what
     * adds up through the day, as in [DailyAverage].
     */
    public fun weekly(values: List<Int?>, open: Int? = null): List<Int?> =
        values.chunked(7).mapIndexed { i, week -> DailyAverage.of(week, open?.minus(i * 7)) }
}
