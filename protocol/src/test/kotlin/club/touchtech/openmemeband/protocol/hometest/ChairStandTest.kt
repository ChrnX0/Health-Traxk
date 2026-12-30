package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.hometest.ChairStand.Place
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChairStandTest {
    // Tables 7 and 8 of the appendix: a man of 45 has a median of 11.5 s, a woman of 85 of 14.9 s.
    @Test
    fun `at the median half of them take longer`() {
        assertEquals(Place(50, 50), ChairStand.place(11.5, 1, 45))
        assertEquals(Place(50, 50), ChairStand.place(14.9, 2, 85))
    }

    @Test
    fun `the quicker, the more of them are behind`() {
        assertEquals(Place(95, 100), ChairStand.place(7.0, 1, 45))
        assertEquals(Place(0, 5), ChairStand.place(19.0, 1, 45))
        // Between the 25th (9.7 s) and the 50th share: 40 in 100 are quicker.
        assertEquals(Place(60, 60), ChairStand.place(10.8, 1, 45))
    }

    @Test
    fun `nobody is compared whom the study did not measure`() {
        assertNull(ChairStand.place(12.0, 1, 44))
        assertNull(ChairStand.place(12.0, 1, 86))
        assertNull(ChairStand.place(12.0, 0, 60))
    }

    @Test
    fun `over fifteen seconds the legs count as weak`() {
        assertFalse(ChairStand.weak(15.0))
        assertTrue(ChairStand.weak(15.1))
    }

    @Test
    fun `two times differ from two and a half seconds on`() {
        assertFalse(ChairStand.differ(12.0, 14.4))
        assertTrue(ChairStand.differ(12.0, 14.5))
        assertTrue(ChairStand.differ(14.5, 12.0))
    }
}
