package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SleepTimingTest {
    @Test
    fun `bedtime near midnight wraps in both directions`() {
        val reference = assertNotNull(SleepTiming.from(listOf(23 * 60 + 50, 0, 10, 23 * 60 + 55, 5)))
        assertEquals(SleepTiming(0, 6, 5), reference)
        assertEquals(-15, reference.difference(23 * 60 + 45))
        assertEquals(20, reference.difference(20))
    }

    @Test
    fun `an observation needs at least three nights and uses the recorded time zone`() {
        assertNull(SleepTiming.from(listOf(15, 25)))
        assertEquals(21 * 60, SleepTiming.localMinute(0, -3 * 3600))
    }

    @Test
    fun `nights at different times never vary by zero`() {
        val reference = assertNotNull(SleepTiming.from(listOf(23 * 60 + 53, 5, 23 * 60 + 53)))
        assertEquals(SleepTiming(23 * 60 + 53, 4, 3), reference)
        assertEquals(0, assertNotNull(SleepTiming.from(listOf(5, 5, 5))).usualDeviationMinutes)
    }

    /** In bed at 23:00 before a day of work and at half past midnight before a Saturday or a Sunday, from a Monday on. */
    private fun nights(days: Long) = (0L until days).map(LocalDate.parse("2026-01-05")::plusDays).map { it to if (week.works(it)) 23 * 60 else 30 }
    private val week = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))

    @Test
    fun `the bedtime before a day off is that of the nights before the other days off`() {
        assertEquals(SleepTiming(23 * 60, 0, 10, DayKind.WORK), SleepTiming.before(DayKind.WORK, nights(14), week))
        assertEquals(SleepTiming(30, 0, 4, DayKind.OFF), SleepTiming.before(DayKind.OFF, nights(14), week))
    }

    @Test
    fun `with fewer than three nights of a kind every night says its bedtime`() {
        // Until the Friday of the second week: ten nights before work and two before a day off.
        assertEquals(SleepTiming(23 * 60, 15, 12), SleepTiming.before(DayKind.OFF, nights(12), week))
        assertEquals(SleepTiming(23 * 60, 0, 10, DayKind.WORK), SleepTiming.before(DayKind.WORK, nights(12), week))
        assertNull(SleepTiming.before(DayKind.OFF, nights(2), week))
    }

    @Test
    fun `nights that are all before work are just the usual ones`() {
        assertEquals(SleepTiming(23 * 60, 0, 5), SleepTiming.before(DayKind.WORK, nights(5), week))
    }
}
