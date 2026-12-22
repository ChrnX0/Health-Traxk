package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class TrendWindowTest {
    private val tuesday = LocalDate.of(2026, 12, 22)

    @Test
    fun `a week is the calendar week and the one before touches it`() {
        val now = TrendWindow.weeks(tuesday, 0, DayOfWeek.SUNDAY)
        assertEquals(TrendWindow(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 26)), now)
        assertEquals(7, now.days.size)
        assertEquals(now.start.minusDays(1), TrendWindow.weeks(tuesday, 1, DayOfWeek.SUNDAY).end)
        assertEquals(LocalDate.of(2026, 12, 21), TrendWindow.weeks(tuesday, 0, DayOfWeek.MONDAY).start)
    }

    @Test
    fun `a month has its own length`() {
        assertEquals(31, TrendWindow.month(tuesday, 0).days.size)
        assertEquals(TrendWindow(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28)), TrendWindow.month(tuesday, 10))
    }

    @Test
    fun `a quarter is thirteen whole weeks ending with this one`() {
        val now = TrendWindow.weeks(tuesday, 0, DayOfWeek.SUNDAY, count = 13)
        assertEquals(91, now.days.size)
        assertEquals(LocalDate.of(2026, 12, 26), now.end)
        assertEquals(now.start.minusDays(1), TrendWindow.weeks(tuesday, 1, DayOfWeek.SUNDAY, count = 13).end)
    }
}
