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

    private fun every(seconds: Int, count: Int) = SleepReadingSeries(seconds, List(count) { SleepReading(it * seconds.toLong(), 55) })

    @Test
    fun `a file with a few readings gives way to the fuller minutes`() {
        val minutes = every(300, 86)
        assertEquals(minutes, MinuteSleepReadings.fuller(every(60, 3), minutes, 0, 25_800))
    }

    @Test
    fun `the file is kept when it covers the night, even with fewer readings`() {
        val file = every(600, 40)
        assertEquals(file, MinuteSleepReadings.fuller(file, every(60, 430), 0, 25_800))
    }

    @Test
    fun `whichever series exists is used`() {
        val series = every(60, 3)
        assertEquals(series, MinuteSleepReadings.fuller(series, null, 0, 1_000))
        assertEquals(series, MinuteSleepReadings.fuller(null, series, 0, 1_000))
        assertNull(MinuteSleepReadings.fuller(null, null, 0, 1_000))
    }
}
