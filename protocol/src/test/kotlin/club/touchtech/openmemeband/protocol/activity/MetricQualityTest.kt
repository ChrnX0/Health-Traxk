package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MetricQualityTest {
    @Test
    fun `well spread readings are good and clustered ones are not`() {
        val hour = 3600L
        val spread = MetricQuality.ofReadings((0 until 48).map { it * 600L }, 0, 8 * hour)
        assertEquals(MetricQuality(MetricQuality.Grade.GOOD, 48, 100), spread)
        // The same number of readings, all in the first 48 minutes.
        val clustered = MetricQuality.ofReadings((0 until 48).map { it * 60L }, 0, 8 * hour)
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, clustered.grade)
        assertEquals(10, clustered.coveragePercent)
    }

    @Test
    fun `a period without readings or without length is not enough`() {
        assertTrue(!MetricQuality.ofReadings(emptyList(), 0, 3600).usable)
        assertTrue(!MetricQuality.ofReadings(listOf(0L), 10, 10).usable)
        // Readings outside the period don't count.
        assertEquals(0, MetricQuality.ofReadings(listOf(-1L, 3600L), 0, 3600).used)
    }

    @Test
    fun `the stretch under way is not missing before its first reading`() {
        val hour = 3600L
        val untilNine = (0 until 9 * 60).map { it * 60L }
        fun at(clock: Long, readings: List<Long> = untilNine, stretch: Int = 600) = MetricQuality.ofReadings(readings, 0, clock, stretch, open = true)
        assertEquals(100, at(9 * hour).coveragePercent)
        assertEquals(100, at(9 * hour + 1).coveragePercent)
        assertEquals(100, at(9 * hour + 599).coveragePercent)
        assertEquals(100, at(9 * hour + 1, stretch = 3600).coveragePercent)
        // Over and without a reading, it is missing.
        assertEquals(98, at(9 * hour + 600).coveragePercent)
        // One with a reading counts from then on: 1 out of 3, not out of 2.
        assertEquals(33, at(1300, listOf(1210L)).coveragePercent)
        assertEquals(MetricQuality(MetricQuality.Grade.NOT_ENOUGH, 0, 0), at(1, emptyList()))
        // A period that is over has none under way.
        assertEquals(98, MetricQuality.ofReadings(untilNine, 0, 9 * hour + 1).coveragePercent)
    }

    @Test
    fun `few readings are not enough however well they cover`() {
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, MetricQuality.of(100, 2, minimum = 3).grade)
    }

    @Test
    fun `the weakest part decides`() {
        val good = MetricQuality.of(90, 10)
        val weak = MetricQuality.of(30, 10)
        assertEquals(weak, MetricQuality.weakest(listOf(good, weak)))
        assertNull(MetricQuality.weakest(emptyList()))
    }
}
