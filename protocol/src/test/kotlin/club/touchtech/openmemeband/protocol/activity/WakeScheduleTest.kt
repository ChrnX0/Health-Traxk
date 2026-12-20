package club.touchtech.openmemeband.protocol.activity

import java.time.LocalTime
import java.time.DayOfWeek
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WakeScheduleTest {
    @Test
    fun `a window after midnight belongs to the preceding wake day`() {
        val monday = 1
        val wake = LocalTime.of(23, 0)
        assertTrue(WakeSchedule.isInWindow(ZonedDateTime.parse("2026-01-06T01:00:00Z"), wake, monday))
        assertFalse(WakeSchedule.isInWindow(ZonedDateTime.parse("2026-01-06T03:00:00Z"), wake, monday))
        assertFalse(WakeSchedule.isInWindow(ZonedDateTime.parse("2026-01-06T01:00:00Z"), wake, 1 shl 1))
        assertTrue(WakeSchedule.isInWindow(ZonedDateTime.parse("2026-01-06T23:10:00Z"), wake, 1 shl 1))
        assertFalse(WakeSchedule.isInWindow(ZonedDateTime.parse("2026-01-06T23:10:00Z"), wake, 0))
        assertTrue(WakeSchedule.isInWindow(ZonedDateTime.parse("2026-01-06T23:10:00Z"), wake, WakeSchedule.ALL_DAYS))
        assertTrue(WakeSchedule.includes(DayOfWeek.SUNDAY, WakeSchedule.ALL_DAYS))
        assertFalse(WakeSchedule.includes(DayOfWeek.SUNDAY, monday))
    }
}
