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
    /** Where about nine in ten of the quarters of each hour fall, also of the hours not read on this day. */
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

        /**
         * [read] has, by the day and the hour, 0 to 23, the average of each quarter of the hour that has one. Null when [date] has too few hours.
         * [scale] is what the number can be.
         */
        public fun of(
            read: Map<LocalDate, Map<Int, List<Double>>>, date: LocalDate, unusual: Set<Long>, calendar: WorkCalendar, scale: ClosedRange<Double>,
        ): DayLevel? {
            val today = read[date].orEmpty().takeIf { it.size >= MIN_HOURS } ?: return null
            val before = read.filterKeys { it >= date.minusDays(PersonalRange.WINDOW_DAYS.toLong()) && it < date }
            val same = before.mapValues { (_, hours) -> hours.filterKeys { it in today } }.filterValues { it.size >= today.size * SHARED }
            val (alike, kind) = same.keys.told(date, unusual, calendar)
            val (known, _) = before.keys.told(date, unusual, calendar)
            return DayLevel(today.average(), PersonalRange.rangeOf(alike.map { same.getValue(it).average() }, STEP), alike.size, kind, hours(known.map(before::getValue), scale))
        }

        private fun Map<Int, List<Double>>.average(): Double = values.sumOf { it.average() } / size

        /** By the quarter, as the line of a day is drawn. Those move more than the averages of whole hours, and a common day would often leave a range made of these. */
        private fun hours(days: List<Map<Int, List<Double>>>, scale: ClosedRange<Double>): Map<Int, ClosedRange<Double>> = (0..23).mapNotNull { hour ->
            val read = days.mapNotNull { it[hour] }.takeIf { it.size >= PersonalRange.MIN_NIGHTS } ?: return@mapNotNull null
            PersonalRange.rangeOf(read.flatten(), STEP)?.let { hour to it.start.coerceIn(scale)..it.endInclusive.coerceIn(scale) }
        }.toMap()

        /** Those of these days that say what is usual on [date], and the kind they are of when they all are of one. */
        private fun Set<LocalDate>.told(date: LocalDate, unusual: Set<Long>, calendar: WorkCalendar): Pair<List<LocalDate>, DayKind?> {
            val ordinary = PersonalRange.ordinaryDays(mapTo(HashSet()) { it.toEpochDay() }, unusual).map(LocalDate::ofEpochDay)
            val kind = calendar.kind(date)
            val alike = ordinary.alike(kind) { calendar.kind(it) }
            return (alike ?: ordinary) to kind.takeIf { alike != null }
        }
    }
}
