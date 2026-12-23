package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExtremeTest {
    private val readings = listOf(60 to 80, 120 to 132, 180 to 132, 240 to 51, 300 to 51)

    @Test
    fun `without the band's word, the first reading that got there says when`() {
        assertEquals(Extreme(132, 120), Extreme.highest(readings, null))
        assertEquals(Extreme(51, 240), Extreme.lowest(readings, null))
    }

    @Test
    fun `the band knows the very second of the same number`() {
        assertEquals(Extreme(132, 125), Extreme.highest(readings, Extreme(132, 125)))
        assertEquals(Extreme(51, 247), Extreme.lowest(readings, Extreme(51, 247)))
        assertEquals(Extreme(132, 120), Extreme.highest(readings, Extreme(132, null)), "the reading still knows")
    }

    @Test
    fun `the band's day covers hours whose minutes never arrived`() {
        assertEquals(Extreme(151, 40_000), Extreme.highest(readings, Extreme(151, 40_000)))
        assertEquals(Extreme(44, null), Extreme.lowest(readings, Extreme(44, null)))
        assertEquals(Extreme(44, 9_000), Extreme.lowest(emptyList(), Extreme(44, 9_000)))
    }

    @Test
    fun `a reading taken after the band's day was read counts`() {
        assertEquals(Extreme(132, 120), Extreme.highest(readings, Extreme(110, 30)))
        assertEquals(Extreme(51, 240), Extreme.lowest(readings, Extreme(60, 30)))
    }

    @Test
    fun `nothing read is nothing, and so is a zero`() {
        assertNull(Extreme.highest(emptyList(), null))
        assertNull(Extreme.lowest(emptyList(), Extreme(0, 0)))
        assertEquals(Extreme(51, 240), Extreme.lowest(readings, Extreme(0, 0)))
    }
}
