package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.hometest.StandTest.Phase
import club.touchtech.openmemeband.protocol.hometest.StandTest.Pressure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StandTestTest {
    @Test
    fun `five minutes lying, then the pressure, then three minutes standing`() {
        assertEquals(Phase.REST, StandTest.phase(lying = 299_999, standing = null))
        assertEquals(Phase.LYING, StandTest.phase(lying = 300_000, standing = null))
        assertEquals(Phase.STANDING, StandTest.phase(lying = 400_000, standing = 0))
        assertEquals(Phase.ONE, StandTest.phase(lying = 460_000, standing = 60_000))
        assertEquals(Phase.WAIT, StandTest.phase(lying = 520_000, standing = 120_000))
        assertEquals(Phase.THREE, StandTest.phase(lying = 580_000, standing = 180_000))
        assertEquals(Phase.OVER, StandTest.phase(lying = 640_000, standing = 240_000))
    }

    @Test
    fun `each pulse is the middle of the readings of its stretch`() {
        // Every second: 60 lying, 90 around the first minute, 80 around the third.
        val lying = (240..299).map { it * 1000L to 60 }
        val standing = (1..200).map { it * 1000L to if (it in 45..75) 90 else if (it in 150..180) 80 else 85 }
        val pulses = StandTest.pulses(lying, standing)
        assertEquals(60, pulses.lying)
        assertEquals(90, pulses.one)
        assertEquals(80, pulses.three)
        assertEquals(30, pulses.rise)
    }

    @Test
    fun `without enough readings there is no pulse`() {
        val pulses = StandTest.pulses(listOf(1000L to 60), emptyList())
        assertNull(pulses.lying)
        assertNull(pulses.rise)
    }

    @Test
    fun `a fall of 20 over 10 is a drop of pressure`() {
        val lying = Pressure(130, 80)
        assertTrue(StandTest.dropped(lying, Pressure(110, 80)))
        assertTrue(StandTest.dropped(lying, Pressure(125, 70)))
        assertFalse(StandTest.dropped(lying, Pressure(111, 71)))
    }
}
