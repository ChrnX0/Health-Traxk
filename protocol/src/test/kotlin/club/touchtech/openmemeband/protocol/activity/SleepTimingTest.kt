package club.touchtech.openmemeband.protocol.activity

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
}
