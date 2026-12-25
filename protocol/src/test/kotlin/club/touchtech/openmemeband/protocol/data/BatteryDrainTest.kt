package club.touchtech.openmemeband.protocol.data

import club.touchtech.openmemeband.protocol.activity.BandUse.Charge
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

    /** From one hour to another, as the band notes it: in seconds. */
    private fun charge(start: Int, end: Int, from: Int, to: Int, full: Boolean = false) = Charge(start * 3_600L, end * 3_600L, from, to, full)

    @Test
    fun `a charge that only the band saw no longer hides what was used`() {
        // Charged far from the phone, up to less than it had before: 60 points in 100 hours, as far as the phone knew.
        val heard = listOf(s(0, 90, profile = "ENDURANCE"), s(100, 30, profile = "TRAINING"))
        val log = BatteryDrain.withCharges(heard, listOf(charge(90, 91, 20, 40)))
        assertEquals(listOf(heard[0], s(90, 20, charging = true, profile = "ENDURANCE"), s(91, 40, profile = "ENDURANCE"), heard[1]), log)
        assertEquals(BatteryDrain.Rate(80 / 99.0 * 24, 99.0, 80), BatteryDrain.rate(log))
        assertEquals(91 * h, BatteryDrain.lastCharge(log))
    }

    @Test
    fun `a full band may lie on the charger for as long as it likes`() {
        // Nobody knows when it was taken off, so what follows counts from the next time that the phone heard of it.
        val log = BatteryDrain.withCharges(listOf(s(0, 70), s(80, 95), s(104, 85)), listOf(charge(30, 31, 60, 100, full = true)))
        assertEquals(BatteryDrain.Rate(20 / 54.0 * 24, 54.0, 20), BatteryDrain.rate(log))
        assertEquals(80 * h, BatteryDrain.lastCharge(log))
    }

    @Test
    fun `a charge that the phone saw too is one charge`() {
        val heard = listOf(s(0, 50), s(24, 40), s(25, 40, charging = true), s(26, 100), s(50, 90))
        val log = BatteryDrain.withCharges(heard, listOf(charge(25, 26, 40, 100, full = true)))
        assertEquals(BatteryDrain.rate(heard), BatteryDrain.rate(log))
        assertEquals(26 * h, BatteryDrain.lastCharge(log))
    }

    @Test
    fun `a charge from before the log says nothing about it`() {
        val heard = listOf(s(10, 50), s(40, 40))
        assertEquals(heard, BatteryDrain.withCharges(heard, listOf(charge(8, 9, 20, 60))))
        assertEquals(emptyList(), BatteryDrain.withCharges(emptyList(), listOf(charge(8, 9, 20, 60))))
    }
}
