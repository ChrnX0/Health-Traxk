package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What changed in the routine over a month or a quarter, next to how much of it was recorded (idea 106).
 * Compares a period with the one just before it, and only when both hold enough days to say so.
 */
public object MonthlyPatterns {
    /** One day; a null field had no data. [bedtime] and [wake] are local minutes of the day (0..1439). */
    public data class Day(
        /** Without work or school, whatever weekday it is ([WorkCalendar.works]). */
        val off: Boolean,
        val steps: Int? = null,
        val sleepMinutes: Int? = null,
        val bedtime: Int? = null,
        val wake: Int? = null,
        val restingHr: Int? = null,
        /** Which day this is (days since 1970), so a change can point back to it. */
        val date: Long? = null,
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
        /** Only differences past [noticeable], largest relative to it first. */
        val changes: List<Change>,
        /** Kinds that both periods cover well enough to compare. */
        val compared: Set<Kind>,
        /** The days off against the others within the period, by the same rule. */
        val off: List<Change>,
    )

    /** Below a third of the days a typical value says little about the period. */
    private const val MIN_SHARE = 1 / 3.0
    private const val MIN_OF_A_KIND = 3
    private const val DAY = 24 * 60

    public fun of(current: List<Day>, previous: List<Day>): Result {
        val coverage = Kind.entries.map { k -> Coverage(k, current.count { it.value(k) != null }, current.size) }
        fun covered(days: List<Day>, k: Kind) = days.isNotEmpty() && days.count { it.value(k) != null } >= maxOf(3.0, days.size * MIN_SHARE)
        val compared = Kind.entries.filter { covered(current, it) && covered(previous, it) }.toSet()
        val (off, others) = current.partition { it.off }
        fun enough(days: List<Day>, k: Kind) = days.count { it.value(k) != null } >= MIN_OF_A_KIND
        return Result(
            coverage = coverage,
            changes = compared.mapNotNull { change(it, previous, current) }.sortedByDescending(::weight),
            compared = compared,
            off = Kind.entries.filter { enough(off, it) && enough(others, it) }.mapNotNull { change(it, others, off) }.sortedByDescending(::weight),
        )
    }

    /** The smallest difference worth a line: day-to-day noise stays out. */
    public fun noticeable(kind: Kind, before: Int): Int = when (kind) {
        Kind.STEPS -> maxOf(500, (before * 0.1).roundToInt())
        Kind.SLEEP, Kind.BEDTIME, Kind.WAKE -> 15
        Kind.RESTING_HR -> 2
    }

    private fun weight(c: Change) = abs(c.delta).toDouble() / noticeable(c.kind, c.before)

    private fun change(kind: Kind, from: List<Day>, to: List<Day>): Change? {
        val before = typical(kind, from.mapNotNull { it.value(kind) })
        val now = typical(kind, to.mapNotNull { it.value(kind) })
        val delta = if (kind.isClock) shortWay(now - before) else now - before
        return Change(kind, before, now, delta, samples(kind, from), samples(kind, to)).takeIf { abs(delta) >= noticeable(kind, before) }
    }

    private fun samples(kind: Kind, days: List<Day>): List<Sample> = days.mapNotNull { d ->
        val date = d.date ?: return@mapNotNull null
        d.value(kind)?.let { Sample(date, it) }
    }

    private val Kind.isClock get() = this == Kind.BEDTIME || this == Kind.WAKE

    private fun shortWay(minutes: Int) = Math.floorMod(minutes + DAY / 2, DAY) - DAY / 2

    /** The mean; for clock times, around the first value, so 23:50 and 00:10 average to midnight. */
    private fun typical(kind: Kind, values: List<Int>): Int {
        if (!kind.isClock) return values.average().roundToInt()
        val base = circularBase(values)
        return Math.floorMod(base + values.map { shortWay(it - base) }.average().roundToInt(), DAY)
    }

    /** The value closest to all the others: a single odd night can't be the reference. */
    private fun circularBase(values: List<Int>): Int = values.minBy { v -> values.sumOf { abs(shortWay(it - v)) } }

    private fun Day.value(kind: Kind): Int? = when (kind) {
        Kind.STEPS -> steps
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
