package club.touchtech.openmemeband.protocol.cpap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CpapMinutesTest {
    private fun minute(at: Int, pressure: Double? = 10.0, leak: Double? = 4.0) = CpapMinute(at * 60L, pressure, 8.0, leak, 14.0, 6.0)

    @Test
    fun `a large leak is counted in minutes and placed when most of it came together`() {
        val night = (0 until 300).map { minute(it, leak = if (it in 100..119 || it == 250) 30.0 else 4.0) }
        assertEquals(LeakOver(21, (100 + 119) * 30L), night.over(24.0))
    }

    @Test
    fun `a leak spread over the night has no hour, and none is told as none`() {
        val spread = (0 until 300).map { minute(it, leak = if (it % 60 == 0) 30.0 else 4.0) }
        assertEquals(LeakOver(5, null), spread.over(24.0))
        assertEquals(LeakOver(0, null), (0 until 10).map { minute(it) }.over(24.0))
        assertNull((0 until 10).map { minute(it, leak = null) }.over(24.0))
    }

    @Test
    fun `the highest pressure is told only when it left the middle of the night`() {
        val night = (0 until 60).map { minute(it, pressure = if (it == 40) 12.4 else 10.0) }
        assertEquals(40 * 60L, night.highestPressure()?.time)
        assertNull((0 until 60).map { minute(it, pressure = if (it == 40) 10.8 else 10.0) }.highestPressure())
        assertNull(listOf(minute(0, pressure = null)).highestPressure())
    }

    @Test
    fun `each hour of the clock has the middle of its minutes`() {
        val night = (50 until 70).map { minute(it, leak = it.toDouble(), pressure = null) }
        val hours = night.byHour(0)
        assertEquals(listOf(0L, 3_600L), hours.map { it.time })
        assertEquals(listOf(54.5, 64.5), hours.map { it.leak })
        assertNull(hours.first().pressure)
    }
}
