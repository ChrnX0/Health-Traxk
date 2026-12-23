package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UsualTest {
    @Test
    fun `the usual is the middle one of a week of days or more`() {
        assertNull(usualOf(List(6) { 9 }))
        assertEquals(9, usualOf(listOf(4, 9, 9, 10, 12, 8, 14)))
        assertEquals(10, usualOf(listOf(4, 9, 9, 10, 12, 10, 14, 13)))
    }

    @Test
    fun `one odd day does not move the usual`() {
        assertEquals(9, usualOf(listOf(4, 9, 9, 10, 12, 8, 180)))
    }
}
