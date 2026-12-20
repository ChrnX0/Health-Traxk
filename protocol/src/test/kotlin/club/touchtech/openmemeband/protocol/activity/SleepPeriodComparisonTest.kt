package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepPeriodComparisonTest {
    @Test
    fun `compares median duration and mean perceived quality`() {
        val current = listOf(
            SleepPeriodComparison.NightEntry(450, 23 * 60, 4),
            SleepPeriodComparison.NightEntry(460, 23 * 60 + 10, 4),
            SleepPeriodComparison.NightEntry(470, 22 * 60 + 50, 5),
        )
        val previous = listOf(
            SleepPeriodComparison.NightEntry(400, 23 * 60 + 30, 3),
            SleepPeriodComparison.NightEntry(410, 23 * 60 + 40, 3),
            SleepPeriodComparison.NightEntry(420, 0, 3),
        )
        val cmp = SleepPeriodComparison.compare(current, previous)
        assertEquals(50, cmp.durationDeltaMinutes)
        assertEquals(4.333, cmp.current.meanQuality!!, 0.01)
        assertEquals(1.333, cmp.qualityDelta!!, 0.01)
    }
}
