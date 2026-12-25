package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepWeekPatternTest {
    private val week = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))

    @Test
    fun `groups by wake day and handles sleep across midnight`() {
        fun night(wake: String): SleepTimingSample {
            val end = Instant.parse(wake).epochSecond
            return SleepTimingSample(end - 8 * 3600, end, 0)
        }
        val samples = listOf("2026-01-03T07:00:00Z", "2026-01-04T07:00:00Z", "2026-01-10T07:00:00Z",
            "2026-01-05T07:00:00Z", "2026-01-06T07:00:00Z", "2026-01-07T07:00:00Z").map(::night)
        val result = SleepWeekPattern.from(samples, week)!!
        assertEquals(23 * 60, result.off.bedtime.typicalMinute)
        assertEquals(3 * 60, result.off.midpoint.typicalMinute)
        assertEquals(7 * 60, result.work.wake.typicalMinute)
        assertNull(SleepWeekPattern.from(samples.drop(1), week))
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
        val result = SleepWeekPattern.from(samples, week)!!
        assertEquals(3, result.off.wake.nights)
        assertEquals(22 * 60, result.off.wake.typicalMinute)
        assertEquals(14 * 60, result.work.bedtime.typicalMinute)
    }

    @Test
    fun `the days off are the user's own, holidays included`() {
        // Off on Mondays and Tuesdays, and on the first of January, a Thursday. Up at 10:00 on those days and at 06:00 on the others.
        val own = WorkCalendar(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), setOf(BrazilHoliday.NEW_YEAR))
        val samples = listOf("2026-01-01T10", "2026-01-02T06", "2026-01-03T06", "2026-01-04T06", "2026-01-05T10", "2026-01-06T10").map {
            val end = Instant.parse("$it:00:00Z").epochSecond
            SleepTimingSample(end - 7 * 3600, end, 0)
        }
        val result = SleepWeekPattern.from(samples, own)!!
        assertEquals(listOf(3, 10 * 60), listOf(result.off.wake.nights, result.off.wake.typicalMinute))
        assertEquals(listOf(3, 6 * 60), listOf(result.work.wake.nights, result.work.wake.typicalMinute))
    }
}
