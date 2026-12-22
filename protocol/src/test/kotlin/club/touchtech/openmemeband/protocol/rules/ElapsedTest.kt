package club.touchtech.openmemeband.protocol.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ElapsedTest {
    @Test
    fun `within the span, and not after it`() {
        assertTrue(Elapsed.within(now = 1_000, last = 1_000, span = 60))
        assertTrue(Elapsed.within(now = 1_059, last = 1_000, span = 60))
        assertFalse(Elapsed.within(now = 1_060, last = 1_000, span = 60))
        assertEquals(1, Elapsed.left(now = 1_059, last = 1_000, span = 60))
        assertEquals(0, Elapsed.left(now = 1_060, last = 1_000, span = 60))
    }

    @Test
    fun `a stamp in the future never blocks`() {
        assertFalse(Elapsed.within(now = 1_000, last = 5_000, span = 60))
        assertEquals(0, Elapsed.left(now = 1_000, last = 5_000, span = 60))
    }
}
