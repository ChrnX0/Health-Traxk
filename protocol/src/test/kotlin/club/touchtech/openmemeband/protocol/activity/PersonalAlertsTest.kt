package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalAlertsTest {
    @Test
    fun `one odd day is never a pattern and a usual one ends it`() {
        assertEquals(1, PersonalAlerts.run(listOf(false, false, true)))
        assertEquals(3, PersonalAlerts.run(listOf(false, true, true, true)))
        assertEquals(0, PersonalAlerts.run(listOf(true, true, false)))
        assertEquals(0, PersonalAlerts.run(listOf(true, true, null)))
    }

    @Test
    fun `one missing day is bridged without being counted and two are not`() {
        assertEquals(2, PersonalAlerts.run(listOf(true, null, true)))
        assertEquals(1, PersonalAlerts.run(listOf(true, null, null, true)))
    }

    @Test
    fun `a run is told once until a usual day comes`() {
        val days = listOf(false, true, true, true)
        assertTrue(PersonalAlerts.due(days, 3, null, 100))
        assertFalse(PersonalAlerts.due(days, 3, 100, 100))
        assertFalse(PersonalAlerts.due(days + true, 3, 100, 101))
        assertTrue(PersonalAlerts.due(listOf(true, true, true, false, true, true, true), 3, 96, 100))
        assertFalse(PersonalAlerts.due(days, 5, null, 100))
    }

    @Test
    fun `values are judged against the user's own usual`() {
        val resting = Readiness.RestingBaseline(mean = 60.0, sd = 1.0, days = 30)
        assertEquals(false, PersonalAlerts.restingUp(62, resting))
        assertEquals(true, PersonalAlerts.restingUp(63, resting))
        assertEquals(false, PersonalAlerts.restingUp(65, resting.copy(sd = 6.0)))
        assertNull(PersonalAlerts.restingUp(63, null))
        assertEquals(true, PersonalAlerts.shortSleep(360, 420))
        assertEquals(false, PersonalAlerts.shortSleep(361, 420))
    }

    @Test
    fun `quiet hours cross midnight`() {
        assertEquals(8 * 60 + 60, PersonalAlerts.quietFor(23 * 60, 22 * 60, 8 * 60))
        assertEquals(60, PersonalAlerts.quietFor(7 * 60, 22 * 60, 8 * 60))
        assertNull(PersonalAlerts.quietFor(8 * 60, 22 * 60, 8 * 60))
        assertNull(PersonalAlerts.quietFor(12 * 60, 9 * 60, 9 * 60))
        assertEquals(30, PersonalAlerts.quietFor(13 * 60, 12 * 60, 13 * 60 + 30))
    }
}
