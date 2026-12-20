package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepRegularityTest {
    @Test
    fun `computes weekday vs weekend shift across midnight`() {
        // 23:00 to 07:00 weekdays (midpoint 03:00), 00:30 to 08:30 weekends (midpoint 04:30 -> 90m shift)
        val day = 86_400L
        val nights = listOf(
            SleepRegularity.Night(0 * day + 23 * 3600, 1 * day + 7 * 3600, 0, isWeekendWake = false),
            SleepRegularity.Night(1 * day + 23 * 3600, 2 * day + 7 * 3600, 0, isWeekendWake = false),
            SleepRegularity.Night(2 * day + 23 * 3600, 3 * day + 7 * 3600, 0, isWeekendWake = false),
            SleepRegularity.Night(4 * day + 0 * 3600 + 1800, 4 * day + 8 * 3600 + 1800, 0, isWeekendWake = true),
            SleepRegularity.Night(5 * day + 0 * 3600 + 1800, 5 * day + 8 * 3600 + 1800, 0, isWeekendWake = true),
            SleepRegularity.Night(6 * day + 0 * 3600 + 1800, 6 * day + 8 * 3600 + 1800, 0, isWeekendWake = true),
        )
        val result = SleepRegularity.compute(nights)
        assertEquals(3, result.weekdayCount)
        assertEquals(3, result.weekendCount)
        assertEquals(23 * 60, result.weekdayBedtimeMinute)
        assertEquals(30, result.weekendBedtimeMinute)
        assertEquals(7 * 60, result.weekdayWakeMinute)
        assertEquals(8 * 60 + 30, result.weekendWakeMinute)
        assertEquals(90, result.midpointShiftMinutes)
    }

    @Test
    fun `returns null shift when weekend sample count is below 3`() {
        val day = 86_400L
        val nights = listOf(
            SleepRegularity.Night(0 * day + 23 * 3600, 1 * day + 7 * 3600, 0, isWeekendWake = false),
            SleepRegularity.Night(1 * day + 23 * 3600, 2 * day + 7 * 3600, 0, isWeekendWake = false),
            SleepRegularity.Night(2 * day + 23 * 3600, 3 * day + 7 * 3600, 0, isWeekendWake = false),
            SleepRegularity.Night(4 * day + 0 * 3600, 4 * day + 8 * 3600, 0, isWeekendWake = true),
        )
        val result = SleepRegularity.compute(nights)
        assertNull(result.midpointShiftMinutes)
        assertNull(result.weekendBedtimeMinute)
    }
}
