package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import kotlin.math.abs

/**
 * The last weeks of each number side by side, each week held against what was usual for the person just before it: the six weeks before its first day,
 * without the unusual ones. So a slow change shows up week by week, and one that has stayed for six weeks has become the usual.
 *
 * The weeks are seven days that end today, not those of the calendar. It says where a week lies, never whether that is good.
 */
public object Weeks {
    public const val COUNT: Int = 12

    /** How far back the days have to be read for all of them. */
    public const val DAYS: Int = COUNT * 7 + PersonalRange.WINDOW_DAYS

    /** Days a week needs for its average to speak for it. */
    public const val MIN_DAYS: Int = 4

    public enum class Place { BELOW, USUAL, ABOVE }

    /**
     * One week of one number. [usual] is where the average of so many days usually lies; null, and [place] with it, while too few days came before. A clock
     * time is told in minutes that may lie below none or past a day.
     */
    public data class Week(
        val first: Long,
        val days: Int,
        val average: Double?,
        val usual: ClosedRange<Double>?,
        val place: Place?,
    ) {
        public val last: Long get() = first + 6
    }

    /** The [weeks] of one number, oldest first. */
    public data class Row(val kind: NumberKind, val source: String?, val weeks: List<Week>)

    /** A row for each number of [known] that is told by its average and has a week to show, in the order of the areas. Of several sources, the one the overview goes by. */
    public fun of(known: List<Known>, today: Long, unusual: Set<Long> = emptySet()): List<Row> = known.filter { it.kind.told == NumberKind.Told.AVERAGE }
        .groupBy { it.kind.key }.values.mapNotNull { of -> row(Overview.lead(of, today)!!, today, unusual) }
        .sortedWith(compareBy({ it.kind.area }, { HealthNumbers.place(it.kind) }))

    private fun row(known: Known, today: Long, unusual: Set<Long>): Row? {
        val kind = known.kind
        val days = known.days.filter { it.value.isFinite() && it.day > today - DAYS && it.day <= today && (it.day < today || !kind.wholeDay) }.unrolled(kind)
        val weeks = (COUNT - 1 downTo 0).map { back ->
            val first = today - 7 * back - 6
            val here = days.filter { it.day in first..first + 6 }
            val average = if (here.size >= MIN_DAYS) here.sumOf { it.value } / here.size else null
            // Who measured the week says whose days it is held against.
            val sources = here.map { it.source }.toSet()
            val before = days.filter { it.day in first - PersonalRange.WINDOW_DAYS until first && it.day !in unusual && sources == setOf(it.source) }
            // What is worth a word comes from those days too: a later week can't change how an earlier one is judged.
            val noticeable = DayNumbers.least(kind.noticeable, before.map { it.value })
            val usual = if (average == null || noticeable == null) null else PersonalRange.rangeOfAverage(before.map { it.value }, here.size, noticeable / 2)
            val place = if (usual == null || noticeable == null || average == null) null else {
                val it = usual
                val middle = (it.start + it.endInclusive) / 2
                when {
                    // Out of the range and far enough from its middle to be worth a word.
                    abs(average - middle) < noticeable || average in it -> Place.USUAL
                    average > middle -> Place.ABOVE
                    else -> Place.BELOW
                }
            }
            Week(first, here.size, average, usual, place)
        }
        return Row(kind, known.source, weeks).takeIf { weeks.any { it.average != null } }
    }

    /** Clock times go round at midnight: they are told from the one closest to all the others. */
    private fun List<Reading>.unrolled(kind: NumberKind): List<Reading> =
        if (!kind.ofClock || isEmpty()) this else zip(TwoGroups.unrolled(map { it.value })) { day, minute -> day.copy(value = minute) }
}
