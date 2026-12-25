package club.touchtech.openmemeband.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** The reader that stands for the band's own in the tests: what it lets through, and what it says of the rest. */
class BandFormatsTest {
    private fun hex(text: String) = text.split(' ').map { it.toInt(16).toByte() }.toByteArray()
    private fun wrong(message: Fields) = BandFormats.read(message.encode()).wrong
    private fun skipped(message: Fields) = BandFormats.read(message.encode()).skipped
    private fun heart(own: Fields) = Fields().int(1, 8).int(2, 11).message(10, Fields().message(8, own))
    private fun heart() = Fields().bool(1, false).int(2, 10).bool(3, true).int(4, 120)
    private fun music(own: Fields) = Fields().int(1, 18).int(2, 1).message(20, Fields().message(1, own))

    @Test
    fun `what a real Band 10 said is read whole`() {
        // What it says by itself once a phone has logged in: docs/protocol/transport.md §5.
        val seen = listOf("08 02 10 2A 22 07 9A 02 04 1A 02 08 00", "08 12 10 00", "08 11 10 07 9A 01 05 3A 03 08 EA 0F")
        for (frame in seen) BandFormats.read(hex(frame)).let { assertEquals(frame, emptyList<String>(), it.wrong + it.skipped) }
    }

    @Test
    fun `a field that always comes can't be missing`() {
        assertEquals(emptyList<String>(), wrong(heart(heart())))
        assertEquals(listOf("10.8.3 is missing", "10.8.4 is missing"), wrong(heart(Fields().bool(1, false).int(2, 10))))
        // Nor in a message inside another, once that one is sent.
        assertEquals(listOf("10.8.8.2 is missing"), wrong(heart(heart().message(8, Fields().bool(1, true)))))
    }

    @Test
    fun `a number has to fit the bytes that the band keeps it in`() {
        assertEquals(emptyList<String>(), wrong(music(Fields().int(1, 1).int(2, 255).int(6, 65_535))))
        assertEquals(listOf("20.1.2 is 256, more than 255"), wrong(music(Fields().int(1, 1).int(2, 256))))
        assertEquals(listOf("20.1.6 is 65536, more than 65535"), wrong(music(Fields().int(1, 1).int(6, 65_536))))
        // A temperature, written as sint: -32,768 is 65,535 and 32,768 is 65,536.
        fun degrees(sint: Int) = Fields().int(1, 10).int(2, 1).message(12, Fields().message(2, Fields().message(1, Fields().text(1, "").text(2, "").text(3, "")).message(2, Fields()
            .message(1, Fields().message(1, Fields().text(1, "").int(2, 0)).message(3, Fields().int(1, sint).int(2, 0))))))
        assertEquals(emptyList<String>(), wrong(degrees(65_535)))
        assertEquals(listOf("12.2.2.1.3.1 is 32768, out of 2 bytes"), wrong(degrees(65_536)))
    }

    @Test
    fun `texts and bytes that have a place of a fixed size have to fit it`() {
        fun recording(id: Int) = Fields().int(1, 18).int(2, 18).message(20, Fields().message(11, Fields().bytes(1, ByteArray(id))))
        assertEquals(emptyList<String>(), wrong(recording(16)) + wrong(recording(0)))
        assertEquals(listOf("20.11.1 has 15 bytes, not 16"), wrong(recording(15)))
        fun network(name: Int, word: Int) = Fields().int(1, 9).int(2, 1).message(11, Fields().message(2, Fields().bytes(1, ByteArray(name)).text(2, "a".repeat(word))))
        assertEquals(emptyList<String>(), wrong(network(20, 15)))
        assertEquals(listOf("11.2.1 has 21 bytes, more than 20", "11.2.2 has 16 bytes, more than 15"), wrong(network(21, 16)))
    }

    @Test
    fun `a value of another kind is misread, and a message cut short can't be read`() {
        assertEquals(listOf("10.8 isn't of its kind"), wrong(Fields().int(1, 8).int(2, 11).message(10, Fields().int(8, 1))))
        assertEquals(listOf("20.1.3 isn't of its kind"), wrong(music(Fields().int(1, 1).int(3, 1))))
        assertEquals(listOf("10 is cut short"), BandFormats.read(hex("08 08 10 0B 52 05 42")).wrong)
        assertEquals(listOf("10.8 is cut short"), BandFormats.read(hex("08 08 10 0B 52 02 42 05")).wrong)
    }

    @Test
    fun `what the band doesn't know, or can't have together, it reads past`() {
        assertEquals(listOf("4.35.1.4 isn't known"), skipped(Fields().int(1, 2).int(2, 15).message(4, Fields().message(35, Fields().message(1, Fields().int(1, 0).int(2, 0).int(4, 1))))))
        assertEquals(listOf("4 and 100 don't go together"), skipped(Fields().int(1, 2).int(2, 47).int(100, 0).message(4, Fields().message(43, Fields().int(1, 0)))))
        assertEquals(listOf("20.1.2 comes 2 times"), skipped(music(Fields().int(1, 1).int(2, 5).int(2, 6))))
        assertEquals(listOf("15 isn't known"), skipped(Fields().int(1, 13).int(2, 0).message(15, Fields())))
    }

    @Test
    fun `any number of them can come one by one or all in one`() {
        fun delete(ids: Fields) = Fields().int(1, 17).int(2, 4).message(19, Fields().message(5, ids))
        assertEquals(emptyList<String>(), wrong(delete(Fields().int(1, 3).int(1, 4))))
        assertEquals(emptyList<String>(), wrong(delete(Fields().bytes(1, byteArrayOf(3, 4)))))
        assertEquals(emptyList<String>(), skipped(delete(Fields().int(1, 3).int(1, 4))))
    }
}
