package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** The workouts added up by week and by month, for the top of the workouts screen and its month headings. */
public object WorkoutLog {
    /** One workout on the day it started. A distance or calories the band didn't give stay null. */
    public data class Entry(val id: Long, val date: LocalDate, val seconds: Int, val meters: Int?, val kcal: Int?)

    /** Sums of a period. [meters] and [kcal] are null when no workout of it had them, which isn't zero. */
    public data class Totals(val count: Int, val seconds: Int, val meters: Int?, val kcal: Int?)

    public data class Week(val window: TrendWindow, val totals: Totals)

    public data class Month(val month: YearMonth, val totals: Totals, val ids: List<Long>)

    /** The last [count] calendar weeks, oldest first and this one last; a week without workouts is all zeros. */
    public fun weeks(entries: List<Entry>, today: LocalDate, firstDay: DayOfWeek, count: Int): List<Week> =
        (count - 1 downTo 0).map { back ->
            val window = TrendWindow.weeks(today, back, firstDay)
            Week(window, totals(entries.filter { it.date >= window.start && it.date <= window.end }))
        }

    /** The months with workouts, newest first, and inside each the workouts in the order they came. */
    public fun months(entries: List<Entry>): List<Month> =
        entries.groupBy { YearMonth.from(it.date) }.toSortedMap(reverseOrder())
            .map { (month, of) -> Month(month, totals(of), of.map { it.id }) }

    private fun totals(of: List<Entry>): Totals = Totals(
        count = of.size,
        seconds = of.sumOf { it.seconds },
        meters = of.mapNotNull { it.meters }.takeIf { it.isNotEmpty() }?.sum(),
        kcal = of.mapNotNull { it.kcal }.takeIf { it.isNotEmpty() }?.sum(),
    )
}
