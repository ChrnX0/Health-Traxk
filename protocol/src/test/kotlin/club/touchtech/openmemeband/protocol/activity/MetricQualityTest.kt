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
