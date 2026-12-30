package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.CARRY
import java.time.LocalDate
import kotlin.math.abs

/**
 * Any number that belongs to a day, such as the steps, the stress or the water that another app was told of: the last four weeks against the four before them.
 *
 * By the same account as the nights of [Habits.lately] ([TwoGroups]). A day off is held only against days off, a number only against those of the same source,
 * the margin counts that a day goes along with the one before it, and all the numbers are looked at together, for about one in twenty of what is told not to
 * be there. Two averages always differ, and one in twenty of forty numbers would stand out on its own with nothing changed.
 *
 * How it was tried on the days of real people: docs/motor-de-descobertas.md.
 */
public object DayNumbers {
    /** The days of each of the two periods, the same as for the nights. */
    public const val PERIOD_DAYS: Int = Habits.PERIOD_DAYS

    /** Days with the number that each of them needs. */
    public const val MIN_DAYS: Int = Habits.MIN_OF_PERIOD

    /** What a number that nobody looked at closer has to change by to be worth a word: this part of how far its days usually lie apart. */
    private const val PART_OF_SPREAD = 0.25

    /** And at least this part of itself, for one that hardly moves. */
    private const val PART_OF_ITSELF = 0.01

    /** One number by the day it belongs to, under the [key] of whoever asks. */
    public data class Series(
        val key: String,
        val days: List<Reading>,
        /** Null where nobody knows it: then it goes by how far the days lie apart. */
        val noticeable: Noticeable? = null,
        /** How much of what sets a day apart the next one usually still has. */
        val carry: Double = CARRY,
        /** What else it is of, such as a part of the body: the numbers of a group are first looked at as a whole. */
        val group: Any? = null,
    )

    /**
     * How the days of the last four weeks lie above (or, negative, below) those of the four before: [by], with its margin, from so many days of the last ones. It is
     * worth a word from [noticeable] on, in the same unit.
     */
    public data class Difference(val key: String, val answer: Habits.Answer, val by: Estimate, val noticeable: Double) {
        /** How large it is beside the smallest one worth a word. */
        public val weight: Double get() = abs(by.value) / noticeable
    }

    /**
     * What each of the [series] did in the [PERIOD_DAYS] up to [last] against as many days before, in their order; one without enough days in both isn't there.
     * The [unusual] days count in neither. By the [calendar], days of work are held only against days of work.
     */
    public fun lately(series: List<Series>, last: Long, unusual: Set<Long> = emptySet(), calendar: WorkCalendar? = null): List<Difference> {
        val now = last - PERIOD_DAYS + 1..last
        val before = last - 2 * PERIOD_DAYS + 1..last - PERIOD_DAYS
        val compared = series.mapNotNull { of ->
            val days = of.days.filter { it.value.isFinite() && it.day !in unusual && (it.day in now || it.day in before) }
            val values = days.map { it.value }
            val noticeable = of.noticeable ?: worth(values) ?: return@mapNotNull null
            // Nothing at all has no part of itself.
            val least = noticeable.from(trimmedMean(values.toDoubleArray())).takeIf { it > 0 } ?: return@mapNotNull null
            fun points(period: LongRange) = days.filter { it.day in period }.sortedBy { it.day }
                .map { TwoGroups.Point(it.day, calendar?.works(LocalDate.ofEpochDay(it.day)) == false, it.source, it.value) }
            val scale = Scale(least / 2, noticeable, of.carry)
            TwoGroups.compare(scale, points(now), points(before), MIN_DAYS, MIN_DAYS, 2 * PERIOD_DAYS - 1)?.let { of to it }
        }
        val groups = compared.map { (of, _) -> of.group }.distinct()
        val limits = groups.zip(TwoGroups.limits(groups.map { group -> compared.filter { (of, _) -> of.group == group }.map { (_, by) -> by.byLuck } })).toMap()
        return compared.map { (of, by) -> by.told(limits.getValue(of.group)).let { Difference(of.key, it.answer, it.by, it.noticeable) } }
    }

    /**
     * The smallest difference worth a word among [values], in their own unit: what [noticeable] says of them, or what the spread of the days
     * says where nobody knows it. Null where there is nothing to tell by.
     */
    internal fun least(noticeable: Noticeable?, values: List<Double>): Double? {
        if (values.isEmpty()) return null
        // Nothing at all has no part of itself.
        return (noticeable ?: worth(values))?.from(trimmedMean(values.toDoubleArray()))?.takeIf { it > 0 }
    }

    /** What would be worth a word of a number that nobody looked at closer. Null when there is none, or it is always nothing. */
    internal fun worth(values: List<Double>): Noticeable? {
        if (values.size < 2) return null
        val sorted = values.toDoubleArray().apply { sort() }
        // Nine in ten of a normal curve lie within 2.56 spreads: from its tenth to its ninetieth in a hundred.
        val spread = (quantile(sorted, 0.9) - quantile(sorted, 0.1)) / 2.56
        return Noticeable(maxOf(PART_OF_SPREAD * spread, PART_OF_ITSELF * abs(trimmedMean(sorted))))
    }
}
