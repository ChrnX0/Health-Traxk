package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class SharesTest {
    @Test
    fun `the parts of a whole make a hundred`() {
        // Rounded one by one: 38 + 26 + 26 + 12 = 102, and 33 + 33 + 33 = 99.
        assertEquals(100, Shares.percents(listOf(375, 255, 255, 115)).sum())
        assertEquals(listOf(34, 33, 33), Shares.percents(listOf(1, 1, 1)))
    }

    @Test
    fun `what is left out of the whole keeps its share`() {
        // An hour of workout with ten minutes below every zone.
        val zones = Shares.percents(listOf(1000, 1000, 1000), whole = 3600)
        assertEquals(listOf(28, 28, 28), zones, "and 16 for the rest")
    }

    @Test
    fun `a part with nothing has nothing`() {
        assertEquals(listOf(0, 100, 0), Shares.percents(listOf(0, 7, 0)))
        assertEquals(listOf(0, 0), Shares.percents(listOf(0, 0)))
        assertEquals(emptyList(), Shares.percents(emptyList()))
    }
}
