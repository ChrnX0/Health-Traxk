package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.pow

/** Many days side by side, midnight to midnight, each as half hours of its ribbon seen from afar. */
public object RibbonField {
    public const val CELLS: Int = 48

    /**
     * [pulse] is against the user's normal at that hour, from -1 to 1; [movement] is 0 to 1. [far] is 1 where the pulse is far enough
     * above the normal for the ribbon of the day to tell it, and -1 where it is as far below.
     */
    public data class Cell(val pulse: Double?, val movement: Double, val asleep: Boolean, val far: Int = 0)

    /**
     * [cells] has one entry per half hour, null where nothing was read. [apart] is what the day has to tell of its pulse: hours above
     * the normal, or below it when negative. It is zero with nothing out of the ordinary, and null with nothing to hold the day against.
     */
    public data class Column(val date: LocalDate, val cells: List<Cell?>, val apart: Double? = null) {
        val hoursRead: Double get() = cells.count { it != null } / 2.0
    }

    /**
     * The days from [from] to [to]. [halfHours] are averages of thirty minutes, dated at their start, and like the [nights] and the
     * [workouts] they begin [PersonalRange.WINDOW_DAYS] earlier. The normal comes from all of them but the [unusual] days, the same for
     * every day shown, so two days with one colour had the same heart rate.
     */
    public fun build(
        from: LocalDate,
        to: LocalDate,
        halfHours: List<DayRibbon.Reading>,
        nights: List<DayRibbon.Night>,
        workouts: List<DayRibbon.Span>,
        zone: ZoneId,
        unusual: Set<Long> = emptySet(),
    ): List<Column> {
        val normal = DayRibbon.normal(halfHours, nights, workouts, zone, unusual)
        val spans = nights.sortedBy { it.start }
        val days = HashMap<Long, Array<Cell?>>()
        var next = 0
        halfHours.sortedBy { it.time }.forEach { r ->
            val hr = r.hr?.takeIf { it > 0 }
            val steps = r.steps ?: 0
            // A zero step count is also what a band on the table reports.
            if (hr == null && steps <= 0) return@forEach
            val middle = r.time + 900
            while (next < spans.size && spans[next].end <= middle) next++
            val asleep = next < spans.size && spans[next].start <= middle
            val local = Instant.ofEpochSecond(r.time).atZone(zone)
            days.getOrPut(local.toLocalDate().toEpochDay()) { arrayOfNulls(CELLS) }[local.hour * 2 + local.minute / 30] = Cell(
                pulse = hr?.let { normal.compare(it.toDouble(), local.hour, asleep) },
                movement = if (asleep) 0.0 else (steps / FULL_STEPS).pow(0.7).coerceAtMost(1.0),
                asleep = asleep,
                far = hr?.let { normal.far(it.toDouble(), local.hour, asleep) } ?: 0,
            )
        }
        return (from.toEpochDay()..to.toEpochDay()).map { day ->
            val cells = days[day] ?: arrayOfNulls(CELLS)
            val before = (day - PersonalRange.WINDOW_DAYS until day).mapNotNull { other -> days[other]?.let { colour(it, cells) }?.let { Reading(other, it) } }
            Column(LocalDate.ofEpochDay(day), cells.toList(), apart(cells, PersonalRange.rangeBefore(before, day, unusual, COLOUR_STEP)))
        }
    }

    /**
     * The average colour of [cells] in the hours that [like] was read too, because a day still going has only its first ones. Null when
     * those are too few to hold one day against another. It makes no lists, because a year on the screen asks this some 15,000 times.
     */
    private fun colour(cells: Array<Cell?>, like: Array<Cell?>): Double? {
        var sum = 0.0
        var count = 0
        for (i in cells.indices) {
            if (like[i]?.pulse == null) continue
            sum += cells[i]?.pulse ?: continue
            count++
        }
        return if (count >= 2 * ActiveDay.WHOLE_DAY_HOURS) sum / count else null
    }

    /**
     * On any ordinary day a sixth of the hours is [CLEAR] of the normal on each side, so to count those says nothing. They are told
     * only of a day that is out of the [usual] range as a whole. Of any other, what is told is an hour or more that is far out.
     */
    private fun apart(cells: Array<Cell?>, usual: ClosedRange<Double>?): Double? {
        if (cells.all { it?.pulse == null }) return null
        val colour = colour(cells, cells)
        if (colour != null && usual != null && colour !in usual) {
            val side = if (colour > usual.endInclusive) 1 else -1
            return side * cells.count { (it?.pulse ?: 0.0) * side >= CLEAR } / 2.0
        }
        val above = cells.count { it?.far == 1 }
        val below = cells.count { it?.far == -1 }
        return if (maxOf(above, below) < 2) 0.0 else if (above >= below) above / 2.0 else -below / 2.0
    }

    /** Half way to the colour's end: two usual spreads is the end itself. */
    private const val CLEAR = 0.5

    /** Two days whose average colours are closer than this look the same: less than half a beat. */
    private const val COLOUR_STEP = 0.05
    private const val FULL_STEPS = 2_400.0
}
