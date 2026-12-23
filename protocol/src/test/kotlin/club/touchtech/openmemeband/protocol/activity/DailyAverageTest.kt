package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DailyAverageTest {
    @Test
    fun `the day still under way does not pull the average down`() {
        assertEquals(10_000, DailyAverage.of(listOf(9_000, 11_000, 2_000), open = 2))
    }

    @Test
    fun `with nothing but today, today is what there is`() {
        assertEquals(2_000, DailyAverage.of(listOf(null, null, 2_000), open = 2))
    }

    @Test
    fun `a finished period uses every day with data`() {
        assertEquals(6, DailyAverage.of(listOf(4, null, 8), open = null))
        assertNull(DailyAverage.of(listOf(null, null), open = 1))
    }
}
