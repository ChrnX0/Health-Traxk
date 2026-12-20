package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class RestingMeasurementTest {
    @Test
    fun `uses valid distinct samples inside the session`() {
        val sample = { time: Long, bpm: Int -> RestingMeasurement.Sample(time, bpm) }
        val result = RestingMeasurement.summarize(100, 160, listOf(
            sample(99, 80), sample(100, 70), sample(120, 80), sample(120, 90),
            sample(150, 60), sample(155, 0), sample(160, 100),
        ))!!
        assertEquals(3, result.samples)
        assertEquals(70, result.medianBpm)
        assertEquals(60, result.minimumBpm)
        assertEquals(80, result.maximumBpm)
        assertEquals(50L, result.observedSeconds)
    }

    @Test
    fun `empty data is unavailable and invalid intervals fail`() {
        assertNull(RestingMeasurement.summarize(10, 20, emptyList()))
        assertFailsWith<IllegalArgumentException> { RestingMeasurement.summarize(20, 20, emptyList()) }
    }

    @Test
    fun `does not discard high updates using a clinical threshold`() {
        val result = RestingMeasurement.summarize(0, 10, listOf(RestingMeasurement.Sample(1, 250)))!!
        assertEquals(250, result.medianBpm)
    }

    @Test
    fun `even sample median does not overflow`() {
        val samples = listOf(RestingMeasurement.Sample(1, Int.MAX_VALUE - 2), RestingMeasurement.Sample(2, Int.MAX_VALUE))
        assertEquals(Int.MAX_VALUE - 1, RestingMeasurement.summarize(0, 10, samples)?.medianBpm)
    }

    @Test
    fun `equal received values in different seconds remain observable`() {
        val result = RestingMeasurement.summarize(0, 10, listOf(
            RestingMeasurement.Sample(1, 70), RestingMeasurement.Sample(2, 70),
        ))!!
        assertEquals(2, result.samples)
        assertEquals(70, result.medianBpm)
        assertEquals(1L, result.observedSeconds)
    }
}
