package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepWeekPatternTest {
    @Test
    fun `groups by wake day and handles sleep across midnight`() {
        fun night(wake: String): SleepTimingSample {
            val end = Instant.parse(wake).epochSecond
            return SleepTimingSample(end - 8 * 3600, end, 0)
        }
        val samples = listOf("2026-01-03T07:00:00Z", "2026-01-04T07:00:00Z", "2026-01-10T07:00:00Z",
            "2026-01-05T07:00:00Z", "2026-01-06T07:00:00Z", "2026-01-07T07:00:00Z").map(::night)
        val result = SleepWeekPattern.from(samples)!!
        assertEquals(23 * 60, result.weekends.bedtime.typicalMinute)
        assertEquals(3 * 60, result.weekends.midpoint.typicalMinute)
        assertEquals(7 * 60, result.weekdays.wake.typicalMinute)
        assertNull(SleepWeekPattern.from(samples.drop(1)))
    }

    @Test
    fun `wake day uses the offset saved with each night`() {
        fun night(utcWake: String): SleepTimingSample {
            val end = Instant.parse(utcWake).epochSecond
            return SleepTimingSample(end - 8 * 3600, end, -3 * 3600)
        }
        // 01:00 UTC on Sunday and Monday is still Saturday and Sunday in UTC-3.
        val samples = listOf("2026-01-04T01:00:00Z", "2026-01-05T01:00:00Z", "2026-01-11T01:00:00Z",
            "2026-01-06T01:00:00Z", "2026-01-07T01:00:00Z", "2026-01-08T01:00:00Z").map(::night)
        val result = SleepWeekPattern.from(samples)!!
        assertEquals(3, result.weekends.wake.nights)
        assertEquals(22 * 60, result.weekends.wake.typicalMinute)
        assertEquals(14 * 60, result.weekdays.bedtime.typicalMinute)
    }
}
