package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepRoutineComparisonTest {
    @Test
    fun `compares windows across midnight without counting duplicate dates`() {
        val today = LocalDate.of(2026, 12, 20)
        val starts = (1L..3L).map { SleepRoutineComparison.Start(today.minusDays(it), 10) } +
            (8L..10L).map { SleepRoutineComparison.Start(today.minusDays(it), 1430) }
        val result = SleepRoutineComparison.compare(today, starts + starts.first())!!
        assertEquals(20, result.differenceMinutes)
        assertEquals(3, result.recentNights)
        assertEquals(3, result.earlierNights)
        assertNull(SleepRoutineComparison.compare(today, starts.drop(1)))
    }

    @Test
    fun `the longest session supplies the start for a duplicated day`() {
        val today = LocalDate.of(2026, 12, 20)
        val starts = (1L..3L).map { SleepRoutineComparison.Start(today.minusDays(it), 120, 60) } +
            (1L..3L).map { SleepRoutineComparison.Start(today.minusDays(it), 60, 420) } +
            (8L..10L).map { SleepRoutineComparison.Start(today.minusDays(it), 60, 420) }
        assertEquals(0, SleepRoutineComparison.compare(today, starts)?.differenceMinutes)
    }
}
