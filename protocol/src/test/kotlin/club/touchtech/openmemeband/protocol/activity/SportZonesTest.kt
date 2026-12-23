package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.SportZones.Method
import club.touchtech.openmemeband.protocol.activity.SportZones.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SportZonesTest {
    private val run = listOf(100, 120, 140, 160, 175)
    private val all = listOf(90, 110, 130, 150, 170)

    @Test
    fun `an older workout keeps the zones it was done with`() {
        val first = Version(1, from = 100, savedAt = 100, method = Method.CUSTOM, limits = all)
        val second = Version(1, from = 200, savedAt = 200, method = Method.CUSTOM, limits = run)
        val history = listOf(second, first)
        assertNull(SportZones.inForce(history, 1, 99))
        assertEquals(all, SportZones.inForce(history, 1, 150)?.limits)
        assertEquals(run, SportZones.inForce(history, 1, 200)?.limits)
    }

    @Test
    fun `a version can be told to cover the past too`() {
        val first = Version(1, 100, 100, Method.CUSTOM, all)
        val past = Version(1, 0, 200, Method.CUSTOM, run)
        assertEquals(run, SportZones.inForce(listOf(first, past), 1, 50)?.limits)
        assertEquals(run, SportZones.inForce(listOf(first, past), 1, 150)?.limits)
    }

    @Test
    fun `a sport's own zones come before the ones for all sports`() {
        val history = listOf(Version(0, 0, 10, Method.CUSTOM, all), Version(1, 0, 5, Method.CUSTOM, run))
        assertEquals(run, SportZones.inForce(history, 1, 50)?.limits)
        assertEquals(all, SportZones.inForce(history, 6, 50)?.limits)
        // Clearing the sport falls back to all sports; clearing that falls back to the band's.
        val cleared = history + Version(1, 60, 60, Method.CUSTOM, null)
        assertEquals(all, SportZones.inForce(cleared, 1, 70)?.limits)
        assertEquals(run, SportZones.inForce(cleared, 1, 50)?.limits)
        assertNull(SportZones.inForce(cleared + Version(0, 60, 60, Method.CUSTOM, null), 1, 70))
    }

    @Test
    fun `limits from max heart rate and reserve`() {
        assertEquals(listOf(93, 112, 130, 149, 167), SportZones.fromMax(185))
        assertEquals(listOf(123, 136, 148, 161, 173), SportZones.fromReserve(185, 60))
        assertTrue(SportZones.valid(SportZones.fromMax(185)))
    }

    @Test
    fun `a rate at exactly 70 % is still in the zone below, as on the band`() {
        assertEquals(134, SportZones.fromMax(190)[2])
        assertEquals(95, SportZones.fromMax(190)[0])
        assertEquals(90, SportZones.fromMax(179)[0])
    }

    @Test
    fun `limits must rise and be possible`() {
        assertFalse(SportZones.valid(listOf(100, 120, 120, 160, 175)))
        assertFalse(SportZones.valid(listOf(100, 120, 140, 160)))
        assertFalse(SportZones.valid(listOf(10, 120, 140, 160, 175)))
    }
}
