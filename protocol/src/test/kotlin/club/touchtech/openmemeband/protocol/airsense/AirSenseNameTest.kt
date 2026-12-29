package club.touchtech.openmemeband.protocol.airsense

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class AirSenseNameTest {
    @Test
    fun `a machine calls itself by the last numbers of its own`() {
        assertEquals("535441", AirSenseName.numbers("ResMed 535441"))
        for (other in listOf(null, "", "ResMed", "ResMed ", "ResMed AirMini", "ResMed 5354x1", "resmed 535441", "ResMed 535441 ", "HEM-6232T", "Xiaomi Smart Band 10 5441")) {
            assertNull(AirSenseName.numbers(other), other)
        }
    }

    @Test
    fun `the name tells one machine from the neighbour's`() {
        assertTrue(AirSenseName.isOf("ResMed 535441", "23221535441"))
        assertFalse(AirSenseName.isOf("ResMed 535442", "23221535441"))
        assertFalse(AirSenseName.isOf(null, "23221535441"))
        assertFalse(AirSenseName.isOf("ResMed", "23221535441"))
        // Two numbers would be the end of one machine in a hundred.
        assertFalse(AirSenseName.isOf("ResMed 41", "23221535441"))
        assertFalse(AirSenseName.isOf("ResMed 535441", ""))
    }

    @Test
    fun `whoever knows its number knows its name`() {
        assertEquals("ResMed 535441", AirSenseName.of("23221535441"))
        assertTrue(AirSenseName.isOf(AirSenseName.of("23221535441"), "23221535441"))
    }

    @Test
    fun `what it is reads as a person would write it, however the machine does`() {
        assertEquals("AirSense 11 AutoSet", AirSenseName.readable("AirSense11AutoSet"))
        assertEquals("AirSense 11 AutoSet", AirSenseName.readable(" AirSense 11 AutoSet "))
        assertEquals("AirCurve 11 VAuto", AirSenseName.readable("AirCurve11VAuto"))
        assertEquals("Something new", AirSenseName.readable("Something new"))
        assertNull(AirSenseName.readable(" "))
        assertNull(AirSenseName.readable(null))
    }
}
