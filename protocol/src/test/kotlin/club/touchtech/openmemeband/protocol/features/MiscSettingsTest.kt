package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MiscSettingsTest {
    private fun fromBand(subtype: Int, body: ProtoWriter) =
        ProtoWriter().uint(1, 2).uint(2, subtype).message(4, ProtoWriter().message(35, body)).toByteArray()

    private fun settings(command: ByteArray) = ProtoMessage.parse(command).message(4)!!.message(35)!!

    @Test
    fun `asks for one group`() {
        val get = ProtoMessage.parse(MiscSettings.request(MiscSettings.WEARING_MODE))
        assertEquals(2, get.int(1))
        assertEquals(14, get.int(2))
        assertEquals(4, get.message(4)!!.message(34)!!.int(1))
    }

    @Test
    fun `reads what the band sent and keeps the rest`() {
        val reply = fromBand(14, ProtoWriter().message(1, ProtoWriter().uint(1, 1).uint(2, 2)))
        val screen = (Incoming.parse(2, 14, reply) as Incoming.Misc).settings
        assertEquals(MiscSettings(wakeScreen = true, onlyWhenLocked = false), screen)

        val change = fromBand(42, ProtoWriter().message(3, ProtoWriter().uint(1, 2)))
        val worn = (Incoming.parse(2, 42, change) as Incoming.Misc).settings
        assertEquals(MiscSettings(wakeScreen = true, onlyWhenLocked = false, wearingMode = 2), screen.with(worn))

        assertNull(Incoming.parse(2, 14, fromBand(14, ProtoWriter())))
    }

    @Test
    fun `writes only what changed`() {
        val locked = settings(MiscSettings.writeNotifications(MiscSettings(onlyWhenLocked = true)))
        assertEquals(setOf(1), locked.fieldNumbers)
        val n = locked.message(1)!!
        assertEquals(0, n.int(1), "0 leaves the screen switch alone")
        assertEquals(1, n.int(2))
        assertNull(n.int(3))
        assertEquals(2, settings(MiscSettings.writeNotifications(MiscSettings(onlyWhenWorn = false))).message(1)!!.int(3))

        val worn = settings(MiscSettings.writeWearingMode(0))
        assertEquals(setOf(3), worn.fieldNumbers)
        assertEquals(0, worn.message(3)!!.int(1), "the wrist is sent, not left out")
        assertFailsWith<IllegalArgumentException> { MiscSettings.writeWearingMode(3) }
    }

    @Test
    fun `write answers are acks`() {
        assertEquals(Incoming.Ack(2, 15, 0), Incoming.parse(2, 15, ProtoWriter().uint(1, 2).uint(2, 15).toByteArray()))
        assertEquals(Incoming.Ack(2, 15, 1), Incoming.parse(2, 15, ProtoWriter().uint(1, 2).uint(2, 15).uint(100, 1).toByteArray()))
    }
}
