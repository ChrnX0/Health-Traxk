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
}
