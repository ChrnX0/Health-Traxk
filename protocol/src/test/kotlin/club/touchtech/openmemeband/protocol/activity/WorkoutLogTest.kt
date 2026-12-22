package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkoutLogTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun entry(date: LocalDate, minutes: Int, meters: Int? = null, kcal: Int? = null) =
        WorkoutLog.Entry(date.toEpochDay(), date, minutes * 60, meters, kcal)

    @Test
    fun `a week adds its own days only and an empty one is zero`() {
        val weeks = WorkoutLog.weeks(
            listOf(entry(today, 40, 6_000, 400), entry(LocalDate.of(2026, 12, 20), 20), entry(LocalDate.of(2026, 12, 19), 90)),
            today, DayOfWeek.SUNDAY, count = 3,
        )
        assertEquals(listOf(0, 90 * 60, 60 * 60), weeks.map { it.totals.seconds })
        assertEquals(WorkoutLog.Totals(2, 60 * 60, 6_000, 400), weeks.last().totals)
        assertNull(weeks[1].totals.meters)
    }

    @Test
    fun `months come newest first and keep the order given`() {
        val list = listOf(entry(today, 40), entry(LocalDate.of(2026, 12, 1), 30), entry(LocalDate.of(2025, 12, 30), 10))
        val months = WorkoutLog.months(list)
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2025, 12)), months.map { it.month })
        assertEquals(list.take(2).map { it.id }, months[0].ids)
        assertEquals(70 * 60, months[0].totals.seconds)
    }

    @Test
    fun `the usual week leaves out this one and the weeks before the first workout`() {
        val list = listOf(entry(today, 500), entry(today.minusWeeks(1), 60), entry(today.minusWeeks(3), 30))
        val weeks = WorkoutLog.weeks(list, today, DayOfWeek.SUNDAY, count = 8)
        // Three finished weeks since the first: 60, 0 and 30 minutes.
        assertEquals(30 * 60, WorkoutLog.usualSeconds(weeks, list.minOf { it.date }))
        assertNull(WorkoutLog.usualSeconds(weeks, today.minusWeeks(2)))
        assertNull(WorkoutLog.usualSeconds(weeks, null))
    }
}
