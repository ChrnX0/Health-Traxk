package club.touchtech.openmemeband.ui.today

import androidx.compose.ui.graphics.Color
import club.touchtech.openmemeband.ui.discoveries.ExplorerData
import club.touchtech.openmemeband.ui.discoveries.Measure
import club.touchtech.openmemeband.ui.discoveries.MeasurePair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class DayBarsTest {
    @Test
    fun `an hour without a reading is empty and an hour of zero is not`() {
        val bars = hourBars(listOf(null, 0, 50, 100, null), now = 3, ahead = Color.Gray, none = Color.Blue) { Color.Red }
        assertEquals(listOf(Color.Transparent, Color.Blue, Color.Red, Color.Red, Color.Gray), bars.map { it.color })
        assertEquals(listOf(null, null, 0.5f, 1f, null), bars.map { it.fraction })
    }

    @Test
    fun `the highest reading stays in the chart when the line averages it`() {
        val line = LineSeries(listOf(0 to 60, 60 to 105, 120 to 70, 5000 to 80), Color.Red)
        val (_, low, high) = line.ranges().single()
        assertEquals(60 to 105, low to high)
    }

    @Test
    fun `a line breaks where the band stopped measuring`() {
        assertEquals("every minute", 30 * 60, readingGap(List(60) { it * 60 to 60 }))
        assertEquals("every half hour", 90 * 60, readingGap(List(20) { it * 1800 to 60 }))
    }

    @Test
    fun `last night answers for yesterday`() {
        val yesterday = LocalDate.of(2026, 12, 22)
        val day = yesterday.toEpochDay()
        val values = Measure.entries.associateWith { emptyMap<Long, Double>() } + mapOf(Measure.STEPS to mapOf(day to 8000.0), Measure.SLEEP to mapOf(day + 1 to 420.0))
        val pair = MeasurePair.of(ExplorerData(yesterday, values), Measure.STEPS, Measure.SLEEP, 30, 1)
        assertEquals(yesterday, pair.day(pair.a.lastIndex))
        assertEquals(8000.0 to 420.0, pair.a.last() to pair.b.last())
        // On the same day, today's steps are still being counted.
        val same = MeasurePair.of(ExplorerData(yesterday, values), Measure.STEPS, Measure.SLEEP, 30, 0)
        assertEquals(yesterday, same.day(same.a.lastIndex))
        assertNull(same.b.last())
    }
}
