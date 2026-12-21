package club.touchtech.openmemeband.protocol.data

import club.touchtech.openmemeband.protocol.data.BatteryDrain.Sample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BatteryDrainTest {
    private val h = 3_600_000L
    private fun s(hour: Int, level: Int, charging: Boolean = false, profile: String? = null) = Sample(hour * h, level, charging, profile)

    @Test
    fun `keeps a sample only when something changed`() {
        val log = listOf(s(0, 90))
        assertNull(BatteryDrain.add(log, s(1, 90)))
        assertNull(BatteryDrain.add(log, s(1, 101)))
        assertNull(BatteryDrain.add(listOf(s(5, 90)), s(4, 80)))
        assertEquals(2, BatteryDrain.add(log, s(1, 89))?.size)
        assertEquals(2, BatteryDrain.add(log, s(1, 90, charging = true))?.size)
    }

    @Test
    fun `charging doesn't count as use`() {
        val log = listOf(s(0, 50), s(24, 40), s(25, 40, charging = true), s(26, 100), s(50, 90))
        val rate = assertNotNull(BatteryDrain.rate(log))
        assertEquals(20, rate.dropped)
        assertEquals(49.0, rate.hours)
        assertEquals(20 / 49.0 * 24, rate.perDay, 1e-9)
        assertEquals(26 * h, BatteryDrain.lastCharge(log))
    }

    @Test
    fun `needs a day and five points`() {
        assertNull(BatteryDrain.rate(listOf(s(0, 90), s(20, 70))))
        assertNull(BatteryDrain.rate(listOf(s(0, 90), s(48, 86))))
        assertNull(BatteryDrain.rate(emptyList()))
    }

    @Test
    fun `profiles are measured apart`() {
        val log = listOf(s(0, 100, profile = "ENDURANCE"), s(48, 95, profile = "TRAINING"), s(72, 75))
        assertEquals(2.5, BatteryDrain.rate(log) { it.profile == "ENDURANCE" }?.perDay)
        assertEquals(20.0, BatteryDrain.rate(log) { it.profile == "TRAINING" }?.perDay)
        assertEquals(30.0, BatteryDrain.rate(log) { it.profile == "TRAINING" }?.daysLeft(600))
    }
}
