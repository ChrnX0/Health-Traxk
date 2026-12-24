package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.features.PhoneUse.Screen
import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class PhoneUseTest {
    /** A question as the band sends it: the type, the subtype and a body of zeros. */
    private fun asked(subtype: Int, field: Int = 16) = ProtoWriter().uint(1, 23).uint(2, subtype)
        .message(25, ProtoWriter().message(field, ProtoWriter().uint(1, 0).uint(2, 0).uint(3, 0)))
        .toByteArray()

    @Test
    fun `the state carries its three fields, zeros included`() {
        // Command{1: 23, 2: 19, 25: {16: {1: held, 2: screen, 3: app type}}}
        assertEquals("08171013" + "ca0109" + "820106" + "080010001800", PhoneUse.state(Screen.OFF).toHex())
        assertEquals("08171013" + "ca0109" + "820106" + "080010011800", PhoneUse.state(Screen.LOCKED).toHex())
        assertEquals("08171013" + "ca0109" + "820106" + "080010021800", PhoneUse.state(Screen.UNLOCKED).toHex())
    }

    @Test
    fun `a trace carries its five numbers, zeros included, and the moves are the second`() {
        // Command{1: 23, 2: 22, 25: {17: {1: last angle, 2: moves, 3: spread, 4: mean, 5: light}}}
        assertEquals("08171016" + "ca010d" + "8a010a" + "08001000180020002800", PhoneUse.trace(0).toHex())
        assertEquals("08171016" + "ca010d" + "8a010a" + "08001003180020002800", PhoneUse.trace(3).toHex())
    }

    @Test
    fun `more moves than the band can count stay the most it can`() {
        // It keeps them in 16 bits with a sign: one more than 32767 would read as less than none.
        assertEquals("08171016" + "ca010f" + "8a010c" + "080010ffff01180020002800", PhoneUse.trace(32_768).toHex())
    }

    /** What the accelerometer of a phone feels, tilted by so many degrees from lying on its back. */
    private fun PhoneUse.Trace.tilted(degrees: Double, noise: Double = 0.0) {
        val angle = Math.toRadians(degrees)
        felt(noise.toFloat(), (9.81 * sin(angle) - noise).toFloat(), (9.81 * cos(angle) + noise).toFloat())
    }

    @Test
    fun `a phone nobody touches doesn't move, however it rests`() {
        for (rest in listOf(0.0, 26.5, 65.0, 180.0)) {
            val trace = PhoneUse.Trace()
            repeat(300) { trace.tilted(rest, noise = if (it % 2 == 0) 0.05 else -0.05) }
            assertEquals(0, trace.moves, "at $rest degrees")
        }
    }

    @Test
    fun `the first reading only says how the phone was, and a tilt of three degrees from there is a move`() {
        for (from in listOf(0.0, 45.0, 90.0, 150.0, 180.0)) {
            val trace = PhoneUse.Trace()
            trace.tilted(from)
            assertEquals(0, trace.moves, "from $from degrees")
            trace.tilted(from + 1)
            assertEquals(0, trace.moves, "from $from degrees")
            trace.tilted(from + 3)
            assertEquals(1, trace.moves, "from $from degrees")
            trace.tilted(from)
            assertEquals(2, trace.moves, "from $from degrees")
        }
    }

    @Test
    fun `a phone that tilts slowly moves too`() {
        val trace = PhoneUse.Trace()
        for (tenths in 0..90) trace.tilted(tenths / 10.0)
        // Nine degrees, a tenth at a time: one move every two degrees.
        assertEquals(4, trace.moves)
    }

    @Test
    fun `the four questions of the band are told apart, with or without their body of zeros`() {
        val questions = mapOf(17 to PhoneUse.Ask.WATCH, 18 to PhoneUse.Ask.STOP_WATCHING, 20 to PhoneUse.Ask.TRACE, 21 to PhoneUse.Ask.FINISH_TRACE)
        questions.forEach { (subtype, ask) ->
            assertEquals(Incoming.PhoneUseAsked(ask), Incoming.parse(23, subtype, asked(subtype)), "$subtype")
            assertEquals(Incoming.PhoneUseAsked(ask), Incoming.parse(23, subtype, asked(subtype, field = 17)), "$subtype")
            assertEquals(Incoming.PhoneUseAsked(ask), Incoming.parse(23, subtype, ProtoWriter().uint(1, 23).uint(2, subtype).toByteArray()), "$subtype")
        }
    }

    @Test
    fun `the rest of type 23 is not a question about the phone`() {
        assertEquals(null, Incoming.parse(23, 0, asked(0)))
        assertEquals(null, Incoming.parse(23, 27, asked(27)))
    }
}
