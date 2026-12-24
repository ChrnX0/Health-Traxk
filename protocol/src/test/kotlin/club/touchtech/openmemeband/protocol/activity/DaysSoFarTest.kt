package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class DaysSoFarTest {
    @Test
    fun `today is not missing before it has what the others have`() {
        assertEquals(3, DaysSoFar.of(listOf(true, true, true, false), open = 3))
        assertEquals(4, DaysSoFar.of(listOf(true, true, true, true), open = 3))
    }

    @Test
    fun `a day that is over counts with or without it`() {
        assertEquals(4, DaysSoFar.of(listOf(true, false, true, false), open = null))
        assertEquals(3, DaysSoFar.of(listOf(true, false, true, false), open = 3))
    }

    @Test
    fun `with nothing but today, today is what there is`() {
        assertEquals(1, DaysSoFar.of(listOf(false), open = 0))
        assertEquals(1, DaysSoFar.of(listOf(true), open = 0))
        assertEquals(0, DaysSoFar.of(emptyList(), open = null))
    }
}
