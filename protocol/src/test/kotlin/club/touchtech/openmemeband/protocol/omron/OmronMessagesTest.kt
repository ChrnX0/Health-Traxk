package club.touchtech.openmemeband.protocol.omron

import club.touchtech.openmemeband.protocol.hex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class OmronMessagesTest {
    /** An answer as a device sends it: its length, what it answers, the address, how many bytes, the bytes, and a check that makes all of it add up to zero. */
    private fun message(type: Int, address: Int, size: Int, vararg rest: Int): ByteArray {
        val body = listOf(rest.size + 7, type shr 8, type and 0xFF, address shr 8, address and 0xFF, size) + rest.toList()
        return (body + body.reduce(Int::xor)).map { it.toByte() }.toByteArray()
    }

    private fun memory(address: Int, bytes: ByteArray) = message(0x8100, address, bytes.size, *bytes.map { it.toInt() and 0xFF }.toIntArray(), 0)

    private fun pieces(message: ByteArray) = message.toList().chunked(16).map { it.toByteArray() }

    @Test
    fun `what is asked is written as the maker's app writes it`() {
        assertContentEquals(hex("0800000000100018"), OmronAsk.begin())
        assertContentEquals(hex("080f000000000007"), OmronAsk.end())
        assertContentEquals(hex("080fffffff0000f8"), OmronAsk.giveUp())
        // Heard between the maker's app and a scale.
        assertContentEquals(hex("08010001a0300098"), OmronAsk.read(OmronBlock(0x01A0, 0x30)))
        assertContentEquals(hex("08010001d03000e8"), OmronAsk.read(OmronBlock(0x01D0, 0x30)))
        assertContentEquals(hex("080100020030003b"), OmronAsk.read(OmronBlock(0x0200, 0x30)))
    }

    @Test
    fun `a block that no message can ask for is refused here, and not by the device`() {
        assertFailsWith<IllegalArgumentException> { OmronBlock(0x10000, 16) }
        assertFailsWith<IllegalArgumentException> { OmronBlock(-1, 16) }
        assertFailsWith<IllegalArgumentException> { OmronBlock(0x02C0, 0) }
        assertFailsWith<IllegalArgumentException> { OmronBlock(0x02C0, 57) }
    }

    @Test
    fun `the answer to a read brings the bytes and the address that they are from`() {
        val bytes = ByteArray(32) { (it * 7).toByte() }
        val answer = assertIs<OmronAnswer.Memory>(OmronAnswer.of(memory(0x02C0, bytes)))
        assertEquals(0x02C0, answer.address)
        assertContentEquals(bytes, answer.bytes)
    }

    @Test
    fun `a read may be refused, with the device's reason`() {
        val answer = assertIs<OmronAnswer.Refused>(OmronAnswer.of(message(0x8100, 0x0860, 0x2A, 0x05)))
        assertEquals(0x0860, answer.address)
        assertEquals(5, answer.code)
    }

    @Test
    fun `a read cut short is no answer, and no refusal either`() {
        assertNull(OmronAnswer.of(message(0x8100, 0x0860, 0x2A, 0x00)))
        assertNull(OmronAnswer.of(message(0x8100, 0x0860, 0x2A, 1, 2, 3, 4, 5, 6, 0)))
    }

    @Test
    fun `the beginning and the end say how they went`() {
        // Beginning, a device also tells what it is, before the code.
        assertEquals(OmronAnswer.Begun(0), OmronAnswer.of(message(0x8000, 0, 16, *IntArray(16) { 0x30 + it }, 0)))
        assertEquals(OmronAnswer.Begun(3), OmronAnswer.of(message(0x8000, 0, 0, 3)))
        assertEquals(OmronAnswer.Ended(0), OmronAnswer.of(hex("088f000000000087")))
        assertEquals(OmronAnswer.Ended(7), OmronAnswer.of(message(0x8F00, 0, 0, 7)))
    }

    @Test
    fun `what doesn't add up, is too short or isn't known is no answer`() {
        val good = memory(0x02C0, ByteArray(14))
        assertNull(OmronAnswer.of(good.copyOf().also { it[9] = 1 }))
        assertNull(OmronAnswer.of(good.copyOf(20)))
        assertNull(OmronAnswer.of(ByteArray(0)))
        assertNull(OmronAnswer.of(hex("07800000000087")))
        assertNull(OmronAnswer.of(message(0x81C0, 0x02A4, 0, 0)))
    }

    @Test
    fun `an answer comes in pieces of 16 bytes, one for each channel, and is whole with the last one`() {
        val whole = memory(0x02C0, ByteArray(32) { it.toByte() })
        val (first, second, third) = pieces(whole)
        val pieces = OmronPieces()
        assertNull(pieces.add(0, first))
        assertEquals(listOf(1, 2), pieces.missing)
        assertNull(pieces.add(1, second))
        assertContentEquals(whole, pieces.add(2, third))
        assertEquals(emptyList(), pieces.missing)
    }

    @Test
    fun `a short answer is whole with its only piece`() {
        assertContentEquals(OmronAsk.end(), OmronPieces().add(0, OmronAsk.end()))
    }

    @Test
    fun `what comes after the length that was announced is left out`() {
        assertContentEquals(OmronAsk.end(), OmronPieces().add(0, OmronAsk.end() + ByteArray(8) { 9 }))
    }

    @Test
    fun `another beginning leaves the half answer before it behind`() {
        val lost = pieces(memory(0x02C0, ByteArray(32) { 1 }))
        val whole = memory(0x02E0, ByteArray(32) { 2 })
        val pieces = OmronPieces()
        pieces.add(0, lost[0])
        pieces.add(1, lost[1])
        assertNull(pieces.add(0, pieces(whole)[0]))
        assertNull(pieces.add(1, pieces(whole)[1]))
        assertContentEquals(whole, pieces.add(2, pieces(whole)[2]))
    }

    @Test
    fun `an answer with a piece cut short isn't filled up with zeros`() {
        // Two equal bytes lost at the end leave the check as it was.
        val whole = memory(0x02C0, ByteArray(24) { if (it > 20) 0x69 else it.toByte() })
        val (first, second) = pieces(whole)
        val pieces = OmronPieces()
        assertNull(pieces.add(0, first))
        assertNull(pieces.add(1, second.copyOf(12)))
        // The next one is put together as if nothing had happened.
        assertNull(pieces.add(0, first))
        assertContentEquals(whole, pieces.add(1, second))
    }

    @Test
    fun `a piece with no beginning, or a length that no device sends, is dropped`() {
        val pieces = OmronPieces()
        assertNull(pieces.add(1, ByteArray(16)))
        assertNull(pieces.add(0, ByteArray(0)))
        assertNull(pieces.add(0, hex("00810002c0200000")))
        assertNull(pieces.add(0, ByteArray(16) { 65 }))
        assertNull(pieces.add(7, ByteArray(16)))
        assertEquals(emptyList(), pieces.missing)
        assertContentEquals(OmronAsk.end(), pieces.add(0, OmronAsk.end()))
    }

    @Test
    fun `the key goes with a letter before it that says what it is for`() {
        val key = ByteArray(16) { (it + 1).toByte() }
        assertContentEquals(hex("01") + key, OmronLock.open(key))
        assertContentEquals(hex("00") + key, OmronLock.newKey(key))
        assertContentEquals(hex("02") + ByteArray(16), OmronLock.mayIGiveAKey())
        assertFailsWith<IllegalArgumentException> { OmronLock.open(ByteArray(15)) }
        assertFailsWith<IllegalArgumentException> { OmronLock.newKey(ByteArray(17)) }
    }

    @Test
    fun `what the lock answers says which question it is about, and how it went`() {
        assertEquals(OmronLock.Answer(OmronLock.About.OPEN, 0), OmronLock.answer(hex("8100")))
        assertEquals(OmronLock.Answer(OmronLock.About.OPEN, 1), OmronLock.answer(hex("8101")))
        assertEquals(OmronLock.Answer(OmronLock.About.READY_FOR_A_KEY, 0), OmronLock.answer(hex("8200")))
        assertEquals(OmronLock.Answer(OmronLock.About.READY_FOR_A_KEY, 15), OmronLock.answer(hex("820f")))
        assertEquals(OmronLock.Answer(OmronLock.About.NEW_KEY, 0), OmronLock.answer(hex("80000000")))
        assertEquals(OmronLock.Answer(OmronLock.About.NEW_KEY, 0), OmronLock.answer(hex("80")))
        assertNull(OmronLock.answer(hex("")))
        assertNull(OmronLock.answer(hex("9100")))
    }

    @Test
    fun `only an answer that tells of an unknown key says that the key is no longer good`() {
        assertEquals(true, OmronLock.Answer(OmronLock.About.OPEN, 1).unknownKey)
        assertEquals(false, OmronLock.Answer(OmronLock.About.OPEN, 0).unknownKey)
        assertEquals(false, OmronLock.Answer(OmronLock.About.OPEN, 4).unknownKey)
        assertEquals(false, OmronLock.Answer(OmronLock.About.NEW_KEY, 1).unknownKey)
    }

    @Test
    fun `not being asked for a new device is told apart from being ready for one`() {
        assertEquals(true, OmronLock.Answer(OmronLock.About.READY_FOR_A_KEY, 0).readyForAKey)
        assertEquals(false, OmronLock.Answer(OmronLock.About.READY_FOR_A_KEY, 15).readyForAKey)
        assertEquals(false, OmronLock.Answer(OmronLock.About.OPEN, 0).readyForAKey)
    }
}
