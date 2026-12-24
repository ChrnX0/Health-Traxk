package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.usual
import kotlin.math.exp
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
    fun `a resting heart rate is up when it is past the usual spread and at least three beats`() {
        val steady = usual(NightMetric.RESTING_HR, 60.0, 1.0)
        assertEquals(false, PersonalAlerts.restingUp(62, steady))
        assertEquals(true, PersonalAlerts.restingUp(63, steady))
        val restless = usual(NightMetric.RESTING_HR, 60.0, 6.0)
        assertEquals(false, PersonalAlerts.restingUp(65, restless))
        assertEquals(true, PersonalAlerts.restingUp(66, restless))
    }

    @Test
    fun `an HRV is down when it is past the usual spread`() {
        val usual = usual(NightMetric.HRV, 50.0, 0.2)
        assertEquals(false, PersonalAlerts.hrvDown(50 * exp(-0.19), usual))
        assertEquals(true, PersonalAlerts.hrvDown(50 * exp(-0.21), usual))
        assertEquals(false, PersonalAlerts.hrvDown(80.0, usual))
    }

    @Test
    fun `a night is short when it is past the usual spread and at least an hour`() {
        val steady = usual(NightMetric.SLEEP_MINUTES, 420.0, 20.0)
        assertEquals(false, PersonalAlerts.shortSleep(361, steady))
        assertEquals(true, PersonalAlerts.shortSleep(360, steady))
        val restless = usual(NightMetric.SLEEP_MINUTES, 420.0, 90.0)
        assertEquals(false, PersonalAlerts.shortSleep(331, restless))
        assertEquals(true, PersonalAlerts.shortSleep(330, restless))
    }

    @Test
    fun `without a measure or a usual there is no answer`() {
        val resting = usual(NightMetric.RESTING_HR, 60.0, 1.0)
        assertNull(PersonalAlerts.restingUp(null, resting))
        assertNull(PersonalAlerts.restingUp(63, null))
        assertNull(PersonalAlerts.hrvDown(null, usual(NightMetric.HRV, 50.0, 0.2)))
        assertNull(PersonalAlerts.hrvDown(20.0, null))
        assertNull(PersonalAlerts.shortSleep(null, usual(NightMetric.SLEEP_MINUTES, 420.0, 20.0)))
        assertNull(PersonalAlerts.shortSleep(200, null))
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
