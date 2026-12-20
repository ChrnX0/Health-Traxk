package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Spo2HistogramTest {
    @Test
    fun `computes bucket counts, min, median, and coverage while filtering invalid values`() {
        val series = SleepReadingSeries(
            intervalSeconds = 60,
            samples = listOf(
                SleepReading(0, 40), // filtered out (<50)
                SleepReading(60, 88),
                SleepReading(120, 92),
                SleepReading(180, 96),
                SleepReading(240, 98),
                SleepReading(300, 99),
                SleepReading(360, 105), // filtered out (>100)
            ),
        )
        val hist = Spo2Histogram.compute(series, sessionStart = 0L, sessionEnd = 600L)!!
        assertEquals(5, hist.sampleCount)
        assertEquals(88, hist.min)
        assertEquals(96, hist.median)
        assertEquals(1, hist.below90)
        assertEquals(1, hist.band90to94)
        assertEquals(1, hist.band95to97)
        assertEquals(2, hist.band98to100)
        assertEquals(50, hist.coveragePercent)
    }

    @Test
    fun `returns null for missing or invalid series`() {
        assertNull(Spo2Histogram.compute(null, 0L, 600L))
        assertNull(Spo2Histogram.compute(SleepReadingSeries(60, listOf(SleepReading(0, 0))), 0L, 600L))
    }
}
