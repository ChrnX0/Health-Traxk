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
    fun `the last months come oldest first, and an empty one is all zeros`() {
        val list = listOf(entry(today, 40, 6_000), entry(LocalDate.of(2026, 12, 1), 30), entry(LocalDate.of(2026, 10, 31), 20, 3_000), entry(LocalDate.of(2026, 9, 30), 90))
        val months = WorkoutLog.months(list, today, count = 3)
        assertEquals(listOf(10, 11, 12).map { YearMonth.of(2026, it) }, months.map { it.month })
        assertEquals(listOf(20 * 60, 0, 70 * 60), months.map { it.totals.seconds })
        assertEquals(listOf(3_000, null, 6_000), months.map { it.totals.meters })
        assertEquals(listOf(1, 0, 2), months.map { it.totals.count })
        assertEquals(list.take(2).map { it.id }, months.last().ids)
    }

    @Test
    fun `the last months cross the end of a year`() {
        val months = WorkoutLog.months(emptyList(), LocalDate.of(2027, 2, 3), count = 12)
        assertEquals(YearMonth.of(2026, 3), months.first().month)
        assertEquals(YearMonth.of(2027, 2), months.last().month)
        assertEquals(12, months.size)
    }

    @Test
    fun `a month under way is held against the same days of the one before`() {
        val list = listOf(entry(today, 40, 6_000), entry(LocalDate.of(2026, 11, 23), 50, 9_000), entry(LocalDate.of(2026, 11, 22), 30, 5_000), entry(LocalDate.of(2026, 11, 1), 20), entry(LocalDate.of(2026, 10, 31), 90, 8_000))
        val before = WorkoutLog.sameDaysBefore(list, today)
        assertEquals(LocalDate.of(2026, 11, 22), before.until)
        assertEquals(false, before.whole)
        assertEquals(WorkoutLog.Totals(2, 50 * 60, 5_000, null), before.totals)
    }

    @Test
    fun `a shorter month before counts whole`() {
        val list = listOf(entry(LocalDate.of(2027, 2, 28), 30), entry(LocalDate.of(2027, 2, 1), 20))
        val before = WorkoutLog.sameDaysBefore(list, LocalDate.of(2027, 3, 30))
        assertEquals(LocalDate.of(2027, 2, 28), before.until)
        assertEquals(true, before.whole)
        assertEquals(50 * 60, before.totals.seconds)
        assertEquals(true, WorkoutLog.sameDaysBefore(list, LocalDate.of(2027, 3, 28)).whole, "the 28th is all of that February")
        assertEquals(false, WorkoutLog.sameDaysBefore(list, LocalDate.of(2027, 3, 27)).whole)
    }
}
