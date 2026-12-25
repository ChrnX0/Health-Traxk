package club.touchtech.openmemeband.protocol.omron

import club.touchtech.openmemeband.protocol.hex
import java.math.BigInteger
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Writes [value] over [size] bits of a record, counted from its very first one. */
internal fun ByteArray.withBits(from: Int, size: Int, value: Int): ByteArray {
    val shift = this.size * 8 - from - size
    val mask = BigInteger.ONE.shiftLeft(size).subtract(BigInteger.ONE).shiftLeft(shift)
    val all = BigInteger(1, this).andNot(mask).or(BigInteger.valueOf(value.toLong()).shiftLeft(shift)).toByteArray()
    return ByteArray(this.size) { all.getOrElse(all.size - this.size + it) { 0 } }
}

class OmronRecordsTest {
    /** Real ones: of a scale and of the very model of monitor, published with hass-omron. */
    private val weighing = hex("a06c5b948a6c401a6327503a6d290e1f1255324612b4c0000019a060ffff9e61")
    private val pressure = hex("5b781a4819d71b42000014006996")

    private fun body(record: ByteArray) = OmronModel.SCALE.reading(record) as BodyReading?

    private fun arm(record: ByteArray) = OmronModel.PRESSURE.reading(record) as PressureReading?

    @Test
    fun `a real weighing tells the weight, what the body is made of, and when`() {
        assertEquals(
            BodyReading(
                at = LocalDateTime.of(2026, 10, 13, 20, 39), kg = 128.3, fat = 36.6, muscle = 25.6, visceral = 20, bmr = 2214, bmi = 39.6,
                number = 25,
            ),
            body(weighing),
        )
    }

    @Test
    fun `the weight and the body mass index tell the height that the scale has for who stood on it`() {
        assertEquals(1.80, body(weighing)!!.height!!, 0.005)
        assertNull(body(weighing.withBits(64, 10, 0))!!.height)
    }

    @Test
    fun `a zero is what the scale didn't measure, and not a measure of zero`() {
        val bare = weighing.withBits(16, 10, 0).withBits(27, 5, 0).withBits(32, 12, 0).withBits(48, 10, 0).withBits(64, 10, 0)
        assertEquals(BodyReading(LocalDateTime.of(2026, 10, 13, 20, 39), 128.3, null, null, null, null, null, 25), body(bare))
    }

    @Test
    fun `the large values that take every bit are read whole`() {
        val large = body(weighing.withBits(16, 10, 550).withBits(48, 10, 450).withBits(27, 5, 30).withBits(32, 12, 3999))!!
        assertEquals(listOf<Any?>(55.0, 45.0, 30, 3999), listOf(large.fat, large.muscle, large.visceral, large.bmr))
    }

    @Test
    fun `half a tenth of a kilo isn't lost`() {
        assertEquals(82.45, body(weighing.withBits(0, 12, 1649).withBits(208, 12, 1649))!!.kg)
    }

    @Test
    fun `a weighing says its weight twice, and one that doesn't agree with itself isn't believed`() {
        assertNull(body(weighing.withBits(0, 12, 1649)))
        assertNull(body(weighing.withBits(208, 12, 1649)))
    }

    @Test
    fun `a scale set to pounds says the first of the two in pounds`() {
        val pounds = weighing.withBits(0, 12, 1414)
        assertNull(body(pounds.withBits(23 * 8, 8, 0)))
        assertEquals(128.3, body(pounds.withBits(23 * 8, 8, 1))!!.kg)
        assertNull(body(weighing.withBits(0, 12, 1420).withBits(23 * 8, 8, 1)))
    }

    @Test
    fun `a weight that no such scale can tell isn't believed`() {
        assertNull(body(weighing.withBits(0, 12, 20).withBits(208, 12, 20)))
    }

    @Test
    fun `a real measurement of the monitor tells both pressures, the pulse and when`() {
        assertEquals(
            PressureReading(
                at = LocalDateTime.of(2026, 6, 14, 23, 45, 2), systolic = 145, diastolic = 91, pulse = 72,
                moved = false, irregular = false, cuffWell = true, wristWell = true,
            ),
            arm(pressure),
        )
    }

    @Test
    fun `what the monitor noticed comes with it`() {
        assertTrue(arm(pressure.withBits(32, 1, 1))!!.moved)
        assertTrue(arm(pressure.withBits(33, 1, 1))!!.irregular)
        assertFalse(arm(pressure.withBits(51, 1, 0))!!.cuffWell)
        assertFalse(arm(pressure.withBits(48, 2, 1))!!.wristWell)
        assertFalse(arm(pressure.withBits(48, 2, 2))!!.wristWell)
        // Nobody knows what the bit between them says.
        assertEquals(arm(pressure), arm(pressure.withBits(50, 1, 1)))
    }

    @Test
    fun `how it was taken makes the numbers doubtful, and beats out of rhythm don't`() {
        val badly = listOf(pressure.withBits(32, 1, 1), pressure.withBits(51, 1, 0), pressure.withBits(48, 2, 1), pressure.withBits(33, 1, 1), pressure).map { arm(it)!!.badlyTaken }
        assertEquals(listOf(true, true, true, false, false), badly)
    }

    @Test
    fun `a very high pressure is told too`() {
        // The monitor goes up to 260 over 215.
        val high = arm(pressure.withBits(8, 8, 260 - 25).withBits(0, 8, 215))!!
        assertEquals(260 to 215, high.systolic to high.diastolic)
    }

    @Test
    fun `pressures that can't be, or a heart that doesn't beat, aren't believed`() {
        assertNull(arm(pressure.withBits(0, 8, 145)))
        assertNull(arm(pressure.withBits(0, 8, 0)))
        assertNull(arm(pressure.withBits(8, 8, 0).withBits(0, 8, 20)))
        assertNull(arm(pressure.withBits(24, 8, 0)))
    }

    @Test
    fun `a day or an hour that doesn't exist isn't believed`() {
        assertNull(body(weighing.withBits(92, 4, 13)))
        assertNull(body(weighing.withBits(96, 5, 0)))
        assertNull(body(weighing.withBits(101, 5, 24)))
        assertNull(body(weighing.withBits(74, 6, 60)))
        assertNull(arm(pressure.withBits(34, 4, 2).withBits(38, 5, 30)))
        assertNull(arm(pressure.withBits(52, 6, 61)))
        // The monitor is known to say 60 and more for the last second of a minute.
        assertEquals(59, arm(pressure.withBits(58, 6, 62))!!.at.second)
    }

    @Test
    fun `a place where nothing was ever written is empty, and isn't a broken one`() {
        for (model in OmronModel.entries) {
            val size = model.blocks(0).last().size
            assertTrue(model.empty(ByteArray(size) { -1 }))
            assertTrue(model.empty(ByteArray(size)))
        }
        assertFalse(OmronModel.SCALE.empty(weighing))
        assertFalse(OmronModel.PRESSURE.empty(pressure))
    }

    @Test
    fun `half a record is none`() {
        assertNull(body(weighing.copyOf(31)))
        assertNull(arm(pressure + 0))
    }
}
