package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.activity.alike
import java.time.LocalDate

/**
 * A number that is read all day long, such as the stress, against what is usual. The average of a day moves with the hours it was read in, down
 * with the night and up with the afternoon, so a day is held against the same hours of the days before it, of work or off as it is.
 */
public data class DayLevel(
    /** The average of the hours read, each counting as much as any other. */
    val value: Double,
    /** Where about nine in ten of those averages fall; null while too few days are known. */
    val range: ClosedRange<Double>?,
    /** On how many days before it those hours were read too. */
    val days: Int,
    /** The kind of day [range] is made of, when only of that one. */
    val of: DayKind?,
    /** What is usual at each hour of the day, also at those not read on this one. */
    val hours: Map<Int, ClosedRange<Double>>,
) {
    /** Where [value] falls in [range]; null while there is none. */
    public val position: PersonalRange.Position?
        get() = range?.let {
            when {
                value < it.start -> PersonalRange.Position.BELOW
                value > it.endInclusive -> PersonalRange.Position.ABOVE
                else -> PersonalRange.Position.WITHIN
            }
        }

    public companion object {
        /** Fewer hours than this say nothing of a day. */
        public const val MIN_HOURS: Int = 3

        /** Of the hours read on the day told of, how many a day before it needs to be held against it. */
        private const val SHARED = 0.75

        /** Less than one point between two days says nothing. */
        private const val STEP = 1.0

        /** [read] has the average of each hour, 0 to 23, by the day it was read on. Null when [date] has too few of them. */
        public fun of(read: Map<LocalDate, Map<Int, Double>>, date: LocalDate, unusual: Set<Long>, calendar: WorkCalendar): DayLevel? {
            val today = read[date].orEmpty().takeIf { it.size >= MIN_HOURS } ?: return null
            val before = read.filterKeys { it >= date.minusDays(PersonalRange.WINDOW_DAYS.toLong()) && it < date }
            val same = before.mapValues { (_, hours) -> hours.filterKeys { it in today } }.filterValues { it.size >= today.size * SHARED }
            val (alike, kind) = same.keys.told(date, unusual, calendar)
            val (known, _) = before.keys.told(date, unusual, calendar)
            return DayLevel(
                today.values.average(),
                PersonalRange.rangeOf(alike.map { same.getValue(it).values.average() }, STEP),
                alike.size,
                kind,
                (0..23).mapNotNull { h -> PersonalRange.rangeOf(known.mapNotNull { before.getValue(it)[h] }, STEP)?.let { h to it } }.toMap(),
            )
        }

        /** Those of these days that say what is usual on [date], and the kind they are of when they all are of one. */
        private fun Set<LocalDate>.told(date: LocalDate, unusual: Set<Long>, calendar: WorkCalendar): Pair<List<LocalDate>, DayKind?> {
            val ordinary = PersonalRange.ordinaryDays(mapTo(HashSet()) { it.toEpochDay() }, unusual).map(LocalDate::ofEpochDay)
            val kind = calendar.kind(date)
            val alike = ordinary.alike(kind) { calendar.kind(it) }
            return (alike ?: ordinary) to kind.takeIf { alike != null }
        }
    }
}
