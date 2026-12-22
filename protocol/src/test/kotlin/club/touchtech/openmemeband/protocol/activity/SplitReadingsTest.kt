package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SplitReadingsTest {
    @Test
    fun `averages by time inside the split only`() {
        val readings = listOf(0L to 100, 60L to 160, 120L to 200)
        assertEquals(130, assertNotNull(SplitReadings.average(readings, 0.0, 120.0, 60)).value)
        // 30 s at 100 and 90 s at 160 when the first split boundary falls between readings.
        assertEquals(SplitReadings.Average(160, 1.0), SplitReadings.average(readings, 60.0, 120.0, 60))
        assertEquals(120, SplitReadings.average(readings, 20.0, 80.0, 60)?.value)
    }

    @Test
    fun `a gap is not filled in`() {
        val readings = listOf(0L to 100, 300L to 180)
        assertNull(SplitReadings.average(readings, 0.0, 300.0, 60))
        assertEquals(0.5, SplitReadings.average(readings, 0.0, 120.0, 60)?.share)
        assertNull(SplitReadings.average(emptyList(), 0.0, 10.0, 60))
        assertNull(SplitReadings.average(readings, 10.0, 10.0, 60))
    }

    @Test
    fun `climb leaves out sensor noise`() {
        assertEquals(0, SplitReadings.ascent(listOf(10.0, 11.0, 10.0, 11.5)))
        assertEquals(15, SplitReadings.ascent(listOf(10.0, 15.0, 5.0, 15.0)))
        assertNull(SplitReadings.ascent(listOf(10.0, null, 12.0)))
        assertNull(SplitReadings.ascent(listOf(10.0)))
    }
}
