package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.features.SportBests.Best
import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The layout was read in the band's own program (docs/protocol/spec-band-settings-extra.md, section 13). */
class SportBestsTest {
    @Test
    fun `a sport goes with its longest time in seconds and its greatest distance in metres`() {
        val run = SportBests(listOf(Best(sport = 1, seconds = 3_723, metres = 10_500)))
        assertEquals("08081034520de2020a0a080801108b1d188452", run.encode().toHex())
    }

    @Test
    fun `each sport has an entry of its own`() {
        val entries = ProtoMessage.parse(SportBests(listOf(Best(1, 3_723, 10_500), Best(6, 7_200, 45_000))).encode()).message(10)!!.message(44)!!.messages(1)
        assertEquals(listOf(listOf(1, 3_723, 10_500), listOf(6, 7_200, 45_000)), entries.map { e -> (1..3).map { e.int(it) } })
    }

    @Test
    fun `what nobody measured goes as 0, which never beats what the band has`() {
        val walk = SportBests(listOf(Best(sport = 2, seconds = 60, metres = 0)))
        assertEquals("08081034520be202080a060802103c1800", walk.encode().toHex())
    }

    @Test
    fun `what the band can't be told of is refused, for it can't be taken back`() {
        assertFailsWith<IllegalArgumentException>("nothing") { SportBests(emptyList()).encode() }
        assertFailsWith<IllegalArgumentException>("a sport with no announcement") { SportBests(listOf(Best(7, 60, 1_000))).encode() }
        assertFailsWith<IllegalArgumentException>("the same sport twice") { SportBests(listOf(Best(1, 60, 1_000), Best(1, 70, 900))).encode() }
        assertFailsWith<IllegalArgumentException>("less than nothing") { SportBests(listOf(Best(1, -1, 1_000))).encode() }
        assertFailsWith<IllegalArgumentException>("less than nothing") { SportBests(listOf(Best(1, 60, -1))).encode() }
    }

    @Test
    fun `a Band 10 answers nothing, and another model may`() {
        assertEquals(Incoming.Ack(8, 52, 0), Incoming.parse(8, 52, hex("08 08 10 34")))
        assertEquals(Incoming.Ack(8, 52, 1), Incoming.parse(8, 52, hex("08 08 10 34 a0 06 01")))
    }
}
