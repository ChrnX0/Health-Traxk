package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class ShownDayTest {
    private val monday = LocalDate.of(2026, 12, 21)

    @Test
    fun `a screen on today follows midnight`() {
        assertEquals(monday.plusDays(1), ShownDay.afterDateChange(monday, monday, monday.plusDays(1)))
        assertEquals(monday.plusDays(3), ShownDay.afterDateChange(monday, monday, monday.plusDays(3)))
    }

    @Test
    fun `a screen on an earlier day stays there`() {
        val past = monday.minusDays(4)
        assertEquals(past, ShownDay.afterDateChange(past, monday, monday.plusDays(1)))
    }

    @Test
    fun `a clock set back leaves no future day`() {
        assertEquals(monday, ShownDay.afterDateChange(monday.plusDays(2), monday.plusDays(2), monday))
        assertEquals(monday, ShownDay.afterDateChange(monday.plusDays(1), monday.plusDays(2), monday))
    }

    @Test
    fun `the night asked for opens, not the newest`() {
        val nights = listOf(monday.minusDays(5), monday.minusDays(3), monday)
        assertEquals(1, ShownDay.nearestIndex(nights, monday.minusDays(3)))
        assertEquals(2, ShownDay.nearestIndex(nights, null))
        assertEquals(1, ShownDay.nearestIndex(nights, monday.minusDays(1)))
        assertEquals(0, ShownDay.nearestIndex(nights, monday.minusDays(30)))
        assertEquals(-1, ShownDay.nearestIndex(emptyList(), monday))
    }
}
