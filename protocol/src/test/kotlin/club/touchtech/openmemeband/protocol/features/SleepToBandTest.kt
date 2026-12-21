package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Built from the format in the official app, not from a capture. */
class SleepToBandTest {
    private val night = SleepToBand(1_766_286_000, 1_766_311_200, -3 * 3600, 390, avgHr = 58, avgSpo2 = 96, score = 81)

    private fun decode(n: SleepToBand): ProtoMessage {
        val cmd = ProtoMessage.parse(n.encode())
        assertEquals(8, cmd.int(1))
        assertEquals(41, cmd.int(2))
        return cmd.message(10)!!.message(37)!!.messages(1).single()
    }

    @Test
    fun `times go in seconds and the zone in quarter hours`() {
        val m = decode(night)
        assertEquals(-12, m.message(1)!!.sint(1))
        assertEquals(390 * 60, m.int(2))
        assertEquals(1_766_286_000, m.uint(3))
        assertEquals(1_766_311_200, m.uint(4))
        assertEquals(58, m.int(5))
        assertEquals(96, m.int(6))
        val d = m.message(7)!!
        assertEquals(25_200, d.int(1))
        assertEquals(81, d.int(3))
    }

    @Test
    fun `unknown values are written as 0`() {
        val m = decode(night.copy(avgHr = null, avgSpo2 = null, score = null))
        assertEquals(0, m.int(5))
        assertEquals(0, m.int(6))
        assertEquals(listOf(0, 0, 0, 0), (2..5).map { m.message(7)!!.int(it) })
    }

    @Test
    fun `impossible nights are refused`() {
        assertFailsWith<IllegalArgumentException> { night.copy(end = night.start).encode() }
        assertFailsWith<IllegalArgumentException> { night.copy(asleepMinutes = 0).encode() }
        assertFailsWith<IllegalArgumentException> { night.copy(asleepMinutes = 421).encode() }
    }

    @Test
    fun `the write is acknowledged`() {
        assertEquals(Incoming.Ack(8, 41, 0), Incoming.parse(8, 41, ProtoWriter().uint(1, 8).uint(2, 41).toByteArray()))
    }
}
