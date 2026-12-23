package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VibrationTest {
    /** Motor on, off, on… in milliseconds, all strong. */
    private fun beats(vararg ms: Int) = Vibration.alternating(ms.toList())

    private fun systemCmd(subtype: Int, system: ProtoWriter?, status: Int? = null) = ProtoWriter().uint(1, 2).uint(2, subtype)
        .apply { if (system != null) message(4, system) }
        .apply { if (status != null) uint(100, status) }
        .toByteArray()

    @Test
    fun `read is a bare 2 slash 46`() {
        assertEquals("0802102e", Vibration.request().toHex())
    }

    @Test
    fun `play carries System 41 with on and off segments, no strength`() {
        // Command{1: 2, 2: 59, 4: System{41: Play{1: Segment{1: on, 2: 80}}}}; field 41 length-delimited is tag ca 02.
        assertEquals("0802103b" + "2209" + "ca0206" + "0a04" + "08011050", Vibration.play(beats(80)).toHex())
        // On 120, off 120 (the false bool is written), on 120.
        assertEquals(
            "0802103b" + "2215" + "ca0212" + "0a0408011078" + "0a0408001078" + "0a0408011078",
            Vibration.play(beats(120, 120, 120)).toHex(),
        )
    }

    @Test
    fun `a rhythm with other strengths writes the strength of every segment`() {
        // Medium 1, a pause 0, light 2, strong 0: the numbers Mi Fitness sends to a band whose list says version 2.
        val rhythm = listOf(
            VibrationSegment(100, VibrationStrength.MEDIUM),
            VibrationSegment(200, null),
            VibrationSegment(300, VibrationStrength.LIGHT),
            VibrationSegment(100, VibrationStrength.STRONG),
        )
        assertEquals(
            "0802103b" + "2225" + "ca0222" + "0a06080110641801" + "0a07080010c8011800" + "0a07080110ac021802" + "0a06080110641800",
            Vibration.play(rhythm).toHex(),
        )
    }

    @Test
    fun `a pattern the band already has is played by its id`() {
        // Command{1: 2, 2: 59, 4: System{41: Play{2: Assignment{1: call, 2: 253}}}}
        assertEquals("0802103b" + "220a" + "ca0207" + "1205" + "080110fd01", Vibration.playStored(1, 253).toHex())
        assertFailsWith<IllegalArgumentException> { Vibration.playStored(1, 0) }
    }

    @Test
    fun `stop is a bare 2 slash 103`() {
        assertEquals("08021067", Vibration.stop().toHex())
    }

    @Test
    fun `play refuses what no client would send`() {
        assertFailsWith<IllegalArgumentException> { Vibration.play(emptyList()) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(beats(0)) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(beats(5_001)) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(Vibration.alternating(List(51) { 100 })) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(Vibration.alternating(List(3) { 4_000 })) }
        // Nothing but pauses would do nothing on the wrist.
        assertFailsWith<IllegalArgumentException> { Vibration.play(listOf(VibrationSegment(200, null))) }
        Vibration.play(Vibration.alternating(List(50) { 200 }))
    }

    @Test
    fun `assign writes both fields, the default too`() {
        // System{39: {1: 4, 2: 0}}; field 39 length-delimited is tag ba 02.
        assertEquals("0802102f" + "2207" + "ba0204" + "08041000", Vibration.assign(4, 0).toHex())
        assertFailsWith<IllegalArgumentException> { Vibration.assign(4, -1) }
    }

    @Test
    fun `create carries id, name, segments and event type`() {
        // System{40: {1: 3, 2: "A", 3: {1: on, 2: 80}, 4: 1}}; field 40 length-delimited is tag c2 02.
        assertEquals("0802103a" + "2210" + "c2020d" + "0803" + "120141" + "1a0408011050" + "2001", Vibration.create(3, "A", beats(80), 1).toHex())
        // 128 is "no vibration" and 233 to 255 are the band's own patterns.
        for (id in listOf(0, 128, 233, 250, 255)) assertFailsWith<IllegalArgumentException> { Vibration.create(id, "A", beats(80), 1) }
        assertFailsWith<IllegalArgumentException> { Vibration.create(3, "A", emptyList(), 1) }
        assertFailsWith<IllegalArgumentException> { Vibration.create(3, " ", beats(80), 1) }
    }

    @Test
    fun `rename carries the id and the new name, nothing else`() {
        // System{40: {1: 3, 2: "Oi"}}
        assertEquals("0802103c" + "2209" + "c20206" + "0803" + "12024f69", Vibration.rename(3, "Oi").toHex())
        for (id in listOf(0, 128, 233, 255)) assertFailsWith<IllegalArgumentException> { Vibration.rename(id, "Oi") }
        assertFailsWith<IllegalArgumentException> { Vibration.rename(3, " ") }
    }

    @Test
    fun `delete carries one id and never one of the band's own`() {
        // System{42: {1: 3}}; field 42 length-delimited is tag d2 02.
        assertEquals("0802103d" + "2205" + "d20202" + "0803", Vibration.delete(3).toHex())
        for (id in listOf(0, 128, 233, 250, 255)) assertFailsWith<IllegalArgumentException> { Vibration.delete(id) }
    }

    @Test
    fun `a new pattern takes the smallest free id, up to what the band holds`() {
        fun list(vararg ids: Int, max: Int? = 50, assigned: Int = 0) =
            VibrationSettings(listOf(VibrationAssignment(4, assigned)), max, ids.map { StoredVibration(it, "p$it", null) }, null)
        assertEquals(1, Vibration.freeId(list()))
        assertEquals(1, Vibration.freeId(list(2, 7, 251)))
        assertEquals(3, Vibration.freeId(list(1, 2, 7)))
        // An event may still point at a pattern that is gone: that number isn't free.
        assertEquals(3, Vibration.freeId(list(1, assigned = 2)))
        // 51 would be past what the band says it holds.
        assertEquals(1, Vibration.freeId(list(50)))
        assertNull(Vibration.freeId(list(1, 2, max = 2)))
        assertNull(Vibration.freeId(list(*IntArray(50) { it + 1 }, max = null)))
    }

    @Test
    fun `change answers carry the status or the vibration ack`() {
        assertEquals(Incoming.VibrationChanged(47, 0, null), Incoming.parse(2, 47, systemCmd(47, null, status = 0)))
        assertEquals(Incoming.VibrationChanged(58, null, 1), Incoming.parse(2, 58, systemCmd(58, ProtoWriter().message(43, ProtoWriter().uint(1, 1)))))
        assertEquals(Incoming.VibrationChanged(60, 0, null), Incoming.parse(2, 60, systemCmd(60, null, status = 0)))
        assertEquals(Incoming.VibrationChanged(61, 0, 2), Incoming.parse(2, 61, systemCmd(61, ProtoWriter().message(43, ProtoWriter().uint(1, 2)), status = 0)))
    }

    @Test
    fun `parses the list answer, unknown fields included`() {
        val list = ProtoWriter()
            .message(1, ProtoWriter().uint(1, 1).uint(2, 0))
            .message(1, ProtoWriter().uint(1, 4).uint(2, 251).uint(3, 7))
            .message(1, ProtoWriter().uint(1, 8).uint(2, 101))
            .uint(2, 50)
            .message(3, ProtoWriter().uint(1, 250).string(2, "Good day"))
            .message(3, ProtoWriter().uint(1, 251).string(2, "Beeper"))
            .message(3, ProtoWriter().uint(1, 101).string(2, "Mine").uint(4, 8))
            .uint(4, 9)
            .uint(12, 1)
        val answer = Incoming.parse(2, 46, systemCmd(46, ProtoWriter().message(38, list)))
        val expected = VibrationSettings(
            assignments = listOf(
                VibrationAssignment(1, 0),
                VibrationAssignment(4, 251, builtInMask = 7),
                VibrationAssignment(8, 101),
            ),
            maxPatterns = 50,
            patterns = listOf(StoredVibration(250, "Good day", null), StoredVibration(251, "Beeper", null), StoredVibration(101, "Mine", 8)),
            version = 9,
            otherFields = listOf(12),
        )
        assertEquals(Incoming.VibrationList(expected, null), answer)
        assertEquals(listOf(250, 251), expected.builtInIds)
        assertEquals(listOf(101), expected.customIds)
    }

    @Test
    fun `parses a hand-built answer`() {
        // System{38: {1: {1: 4, 2: 0}, 2: 50, 3: {1: 255, 2: "W"}}}
        val bytes = hex("0802102e 2213 b20210 0a0408041000 1032 1a06 08ff01 120157")
        val settings = (Incoming.parse(2, 46, bytes) as Incoming.VibrationList).settings!!
        assertEquals(listOf(VibrationAssignment(4, 0)), settings.assignments)
        assertEquals(50, settings.maxPatterns)
        assertEquals(listOf(StoredVibration(255, "W", null)), settings.patterns)
        assertTrue(settings.patterns.single().builtIn)
        assertNull(settings.version)
    }

    @Test
    fun `each event says which of the band's own patterns it offers`() {
        fun builtIns(mask: Long?) = VibrationAssignment(1, 0, mask).builtIns
        // What a Band 10 (firmware 3.2.7) sent for calls, alarms and app notifications.
        assertEquals(listOf(253, 252), builtIns(12))
        assertEquals(listOf(251, 250), builtIns(48))
        assertEquals(listOf(255, 254), builtIns(3))
        // Bit 31 is "no vibration".
        assertEquals(listOf(Vibration.NO_VIBRATION), builtIns(0x8000_0000))
        assertEquals((255 downTo 233).toList(), builtIns(0x7f_ffff))
        // Bits no client knows stay out.
        assertEquals(emptyList(), builtIns(0x7f80_0000))
        assertEquals(emptyList(), builtIns(null))
    }

    @Test
    fun `strength is only for a list of version 2`() {
        fun list(version: Int?) = VibrationSettings(emptyList(), 50, emptyList(), version)
        assertTrue(list(2).hasStrength)
        for (version in listOf(null, 0, 1, 3)) assertFalse(list(version).hasStrength)
    }

    @Test
    fun `a status-only list answer keeps the status`() {
        assertEquals(Incoming.VibrationList(null, 1), Incoming.parse(2, 46, systemCmd(46, null, status = 1)))
    }

    @Test
    fun `play answers carry the status, the vibration ack, or neither`() {
        assertEquals(Incoming.VibrationPlayed(0, null), Incoming.parse(2, 59, systemCmd(59, null, status = 0)))
        assertEquals(Incoming.VibrationPlayed(null, 2), Incoming.parse(2, 59, systemCmd(59, ProtoWriter().message(43, ProtoWriter().uint(1, 2)))))
        // An empty ack message is proto2 "0 left out".
        assertEquals(Incoming.VibrationPlayed(null, 0), Incoming.parse(2, 59, systemCmd(59, ProtoWriter().message(43, ProtoWriter()))))
        assertEquals(Incoming.VibrationPlayed(null, null), Incoming.parse(2, 59, systemCmd(59, null)))
    }

    @Test
    fun `the vibration capability bit is set in the user's word`() {
        assertTrue(BandCapabilities(0xf7efff3fL).vibrationPatterns)
    }
}
