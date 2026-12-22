package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.pow

/** Many days side by side, midnight to midnight, each as half hours of its ribbon seen from afar. */
public object RibbonField {
    public const val CELLS: Int = 48

    /** [pulse] is against the user's normal at that hour, from -1 to 1; [movement] is 0 to 1. */
    public data class Cell(val pulse: Double?, val movement: Double, val asleep: Boolean)

    /** [cells] has one entry per half hour, null where nothing was read. */
    public data class Column(val date: LocalDate, val cells: List<Cell?>) {
        val hoursRead: Double get() = cells.count { it != null } / 2.0
        val hoursAbove: Double get() = cells.count { (it?.pulse ?: 0.0) >= CLEAR } / 2.0
        val hoursBelow: Double get() = cells.count { (it?.pulse ?: 0.0) <= -CLEAR } / 2.0
    }

    /**
     * The days from [from] to [to]. [halfHours] are averages of thirty minutes, dated at their start. The normal
     * comes from [history], the same for every day shown, so two days with one colour had the same heart rate.
     */
    public fun build(
        from: LocalDate,
        to: LocalDate,
        halfHours: List<DayRibbon.Reading>,
        nights: List<DayRibbon.Night>,
        history: List<DayRibbon.Reading>,
        historyNights: List<DayRibbon.Night>,
        historyWorkouts: List<DayRibbon.Span>,
        zone: ZoneId,
    ): List<Column> {
        val normal = DayRibbon.normal(history, historyNights, historyWorkouts, zone)
        val spans = nights.sortedBy { it.start }
        val days = HashMap<LocalDate, Array<Cell?>>()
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
            val date = local.toLocalDate()
            if (date < from || date > to) return@forEach
            days.getOrPut(date) { arrayOfNulls(CELLS) }[local.hour * 2 + local.minute / 30] = Cell(
                pulse = hr?.let { normal.compare(it.toDouble(), local.hour, asleep) },
                movement = if (asleep) 0.0 else (steps / FULL_STEPS).pow(0.7).coerceAtMost(1.0),
                asleep = asleep,
            )
        }
        return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }
            .map { d -> Column(d, days[d]?.toList() ?: List(CELLS) { null }) }.toList()
    }

    /** Half way to the colour's end: two usual spreads is the end itself. */
    private const val CLEAR = 0.5
    private const val FULL_STEPS = 2_400.0
}
