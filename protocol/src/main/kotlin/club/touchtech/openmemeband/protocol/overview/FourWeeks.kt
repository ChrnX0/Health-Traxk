package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Luck
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** The four weeks up to today that the overview speaks of, and what the days in them say together. Everything older says nothing of now. */
public object FourWeeks {
    public const val DAYS: Int = DayNumbers.PERIOD_DAYS

    /** With the four before them, which they are held against. */
    public const val BOTH: Int = 2 * DAYS

    private const val WEEK = 7
    private const val MINUTES = 24 * 60.0

    /** Those that [kind] can have a number of on [today]: a whole day isn't known before it is over. */
    public fun of(kind: NumberKind, today: Long): LongRange = today - DAYS + 1..if (kind.wholeDay) today - 1 else today

    /**
     * What the [days] in the four weeks up to [today] are on average, and how far that of all of them may lie from it for the ones that nobody measured. With
     * every day known there is nothing left to guess, and the margin is none; a run of days without any leaves more open than as many here and there. The
     * margin is without end for a single day. Null without any.
     */
    public fun average(kind: NumberKind, days: List<Reading>, today: Long): Estimate? {
        val all = of(kind, today)
        val there = days.filter { it.day in all && it.value.isFinite() }.sortedBy { it.day }
        if (there.isEmpty()) return null
        val values = there.map { it.value }.let { if (kind.ofClock) TwoGroups.unrolled(it) else it }
        val mean = values.average()
        val wanted = all.count()
        val margin = when {
            there.size == wanted -> 0.0
            there.size == 1 -> Double.POSITIVE_INFINITY
            else -> {
                val known = there.mapTo(HashSet()) { it.day }
                val pulls = all.associateWith { (if (it in known) 1.0 / known.size else 0.0) - 1.0 / wanted }
                val spread = sqrt(values.sumOf { (it - mean).pow(2) } / (values.size - 1))
                Luck(spread * sqrt(TwoGroups.together(pulls, kind.carry)), values.size - 1.0).margin
            }
        }
        // Told as a time of the day, but its two ends stay beside it.
        val told = if (kind.ofClock) mean.mod(MINUTES) else mean
        return Estimate(told, told - margin, told + margin, there.size)
    }

    /** The average of each of the eight weeks up to [today], the last one last. Null for one without any day. */
    public fun weeks(kind: NumberKind, days: List<Reading>, today: Long): List<Double?> {
        val last = of(kind, today).last
        val there = days.filter { it.day in last - BOTH + 1..last && it.value.isFinite() }.sortedBy { it.day }
        if (there.isEmpty()) return List(BOTH / WEEK) { null }
        val values = there.map { it.value }.let { if (kind.ofClock) TwoGroups.unrolled(it) else it }
        return List(BOTH / WEEK) { i ->
            val to = last - (BOTH / WEEK - 1 - i) * WEEK
            there.indices.filter { there[it].day in to - WEEK + 1..to }.map(values::get).takeIf { it.isNotEmpty() }?.average()
        }
    }

    /** The [days] with their numbers as a drawing puts them one over the other: a bedtime past midnight comes after one of the evening, and may be more than a day has. */
    public fun drawn(kind: NumberKind, days: List<Reading>): List<Reading> {
        val there = days.filter { it.value.isFinite() }.sortedBy { it.day }
        return if (kind.ofClock && there.isNotEmpty()) there.zip(TwoGroups.unrolled(there.map { it.value })) { day, value -> day.copy(value = value) } else there
    }

    /**
     * From where to where a drawing of [values] goes. It spans [LEAST_SPAN] times the smallest difference worth a word at the least, or what isn't worth one would
     * look like a mountain. Null without any.
     */
    public fun span(kind: NumberKind, values: List<Double>): ClosedFloatingPointRange<Double>? {
        val low = values.minOrNull() ?: return null
        val high = values.max()
        val middle = (low + high) / 2
        val half = maxOf((high - low) / 2, LEAST_SPAN / 2 * (kind.noticeable?.from(middle) ?: (abs(middle) * SHARE)))
        // A number that is always none has nothing around it.
        return if (half > 0) middle - half..middle + half else middle - 1..middle + 1
    }

    private const val LEAST_SPAN = 4.0

    /** Of itself: what counts as worth a word of a number that nobody looked at closer. */
    private const val SHARE = 0.025
}
