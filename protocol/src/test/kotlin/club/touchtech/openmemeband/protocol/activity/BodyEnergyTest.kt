package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BodyEnergyTest {
    private val day = listOf(0 to 40, 3600 to 70, 7200 to 90, 40_000 to 60, 50_000 to 65, 80_000 to 30)

    @Test
    fun `adds up what was gained and spent, whatever the order`() {
        val expected = BodyEnergy(first = 40, last = 30, lastSecond = 80_000, high = 90, low = 30, gained = 55, spent = 65)
        assertEquals(expected, BodyEnergy.of(day))
        assertEquals(expected, BodyEnergy.of(day.reversed()))
        // What is left is what there was, plus the gains, minus what was spent.
        assertEquals(expected.last, expected.first + expected.gained - expected.spent)
    }

    @Test
    fun `a single reading has no gains, and no reading has no day`() {
        assertEquals(BodyEnergy(50, 50, 60, 50, 50, 0, 0), BodyEnergy.of(listOf(60 to 50)))
        assertNull(BodyEnergy.of(emptyList()))
    }

    @Test
    fun `finds the reading near a moment, but not one hours away`() {
        assertEquals(90, BodyEnergy.near(day, 7000))
        assertNull(BodyEnergy.near(day, 20_000))
        assertNull(BodyEnergy.near(emptyList(), 0))
    }
}
