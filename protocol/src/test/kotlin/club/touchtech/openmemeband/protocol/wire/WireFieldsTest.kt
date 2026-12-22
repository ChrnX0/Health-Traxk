package club.touchtech.openmemeband.protocol.wire

import club.touchtech.openmemeband.protocol.features.RawFields
import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The one field reader behind ProtoMessage, ProtoPatch, ProtoDump and RawFields. */
class WireFieldsTest {

    @Test
    fun `splits every wire type and keeps the exact bytes`() {
        val fields = wireFields(hex("08 96 01  11 01 02 03 04 05 06 07 08  1a 02 aa bb  25 0a 0b 0c 0d"))
        assertEquals(listOf(1, 2, 3, 4), fields.map { it.number })
        assertEquals(listOf(WIRE_VARINT, WIRE_FIXED64, WIRE_LENGTH, WIRE_FIXED32), fields.map { it.wire })
        assertEquals(150L, fields[0].varint)
        assertEquals(listOf("9601", "0102030405060708", "aabb", "0a0b0c0d"), fields.map { it.value().toHex() })
        assertEquals(listOf("089601", "110102030405060708", "1a02aabb", "250a0b0c0d"), fields.map { it.encoded().toHex() })
    }

    @Test
    fun `keeps a varint the band wrote with padding`() {
        // 1 written in two bytes: valid, and it must go back exactly like that.
        val padded = hex("08 81 00 10 05")
        assertEquals(1L, wireFields(padded).first().varint)
        assertEquals("0881001006", ProtoPatch(padded).uint(2, 6).toByteArray().toHex())
    }

    @Test
    fun `reads a ten byte varint and refuses an eleventh`() {
        assertEquals(-1L, wireFields(hex("08 ff ff ff ff ff ff ff ff ff 01")).single().varint)
        assertFailsWith<ProtoException> { wireFields(hex("08 ff ff ff ff ff ff ff ff ff ff 01")) }
    }

    @Test
    fun `every reader refuses the same broken messages`() {
        val broken = listOf(
            "08" to "varint missing",
            "08 ff" to "varint cut short",
            "11 01 02" to "fixed64 cut short",
            "0a 05 aa bb" to "length past the end",
            "0a ff ff ff ff ff ff ff ff ff 01" to "negative length",
            "25 01 02 03" to "fixed32 cut short",
            "0b" to "group, which the band never sends",
        )
        for ((bytes, why) in broken) {
            val raw = hex(bytes)
            assertFailsWith<ProtoException>(why) { ProtoMessage.parse(raw) }
            assertFailsWith<ProtoException>(why) { ProtoPatch(raw) }
            assertFailsWith<ProtoException>(why) { RawFields.repeated(raw, 1) }
            assertEquals("<${raw.toHex()}>", ProtoDump.describe(raw), why)
        }
    }

    @Test
    fun `only the parser and the dump refuse field number 0`() {
        val raw = hex("00 01 08 02")
        assertFailsWith<ProtoException> { ProtoMessage.parse(raw) }
        assertEquals("<00010802>", ProtoDump.describe(raw))
        // A patch keeps what it doesn't understand.
        assertEquals("00010803", ProtoPatch(raw).uint(1, 3).toByteArray().toHex())
    }
}
