package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MinuteSleepReadingsTest {
    @Test
    fun `keeps only the night's own readings and finds how often they come`() {
        val values = listOf(500L to 60, 1_000L to 55, 1_600L to 0, 2_200L to null, 1_120L to 54, 1_060L to 53, 3_000L to 70)
        val series = MinuteSleepReadings.series(values, 1_000, 3_000)!!
        assertEquals(60, series.intervalSeconds)
        assertEquals(listOf(1_000L to 55, 1_060L to 53, 1_120L to 54), series.samples.map { it.time to it.value })
    }

    @Test
    fun `nothing recorded gives nothing`() {
        assertNull(MinuteSleepReadings.series(listOf(1_000L to null, 1_060L to 0), 0, 5_000))
    }
}
