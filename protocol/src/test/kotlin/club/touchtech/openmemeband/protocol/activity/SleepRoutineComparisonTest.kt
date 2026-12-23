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

    @Test
    fun `bed at ten past midnight and again before the next one are two evenings`() {
        val today = LocalDate.of(2026, 12, 20)
        // To bed at 00:10 and 23:50 of the 17th, and at 23:55 of the 18th: three nights on two calendar dates.
        val recent = listOf(
            SleepRoutineComparison.Start(today.minusDays(3), 10, 420),
            SleepRoutineComparison.Start(today.minusDays(3), 1430, 420),
            SleepRoutineComparison.Start(today.minusDays(2), 1435, 420),
        )
        val earlier = (8L..10L).map { SleepRoutineComparison.Start(today.minusDays(it), 1430, 420) }
        assertEquals(3, SleepRoutineComparison.compare(today, recent + earlier)?.recentNights)
    }
}
