package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepReadingSourcesTest {
    private val first = ActivityFileId(100, 0, 4, 0, 8, 0)
    private val second = ActivityFileId(200, 0, 5, 0, 8, 0)

    @Test
    fun `choose each sensor by occupied intervals and retain its file`() {
        val a = SleepReadings(SleepReadingSeries(10, listOf(SleepReading(0, 60), SleepReading(1, 61))),
            SleepReadingSeries(20, listOf(SleepReading(20, 97))))
        val b = SleepReadings(SleepReadingSeries(10, listOf(SleepReading(0, 62), SleepReading(10, 63))), null)
        val result = SleepReadingSources.select(listOf(first to a, second to b), 0, 40)
        assertEquals(second, result.heartRate?.file)
        assertEquals(first, result.oxygen?.file)
        assertEquals(listOf(62, 63), result.readings.heartRate?.samples?.map { it.value })
    }

    @Test
    fun `ignore missing invalid and out of range samples`() {
        val bad = SleepReadings(SleepReadingSeries(0, listOf(SleepReading(5, 60))),
            SleepReadingSeries(10, listOf(SleepReading(50, 98))))
        val result = SleepReadingSources.select(listOf(first to bad), 0, 40)
        assertNull(result.heartRate)
        assertNull(result.oxygen)
        assertNull(SleepReadingSources.select(listOf(first to bad), 10, 10).heartRate)
    }
}
