package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ScreenshotsTest {
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(500) { it.toByte() }

    private fun whole(image: ByteArray = png): ByteArray {
        val name = "shot/1.png".toByteArray()
        val body = byteArrayOf(name.size.toByte()) + name + ByteArray(5) { 9 } + image
        val crc = CRC32().apply { update(body) }.value
        return body + ByteArray(4) { (crc shr (8 * it)).toByte() }
    }

    private fun segments(raw: ByteArray, size: Int = 200): List<ByteArray> {
        val parts = raw.toList().chunked(size)
        return parts.mapIndexed { i, p ->
            byteArrayOf(0, 0x85.toByte(), parts.size.toByte(), (parts.size shr 8).toByte(), (i + 1).toByte(), ((i + 1) shr 8).toByte()) + p.toByteArray()
        }
    }

    @Test
    fun `the request has no body`() {
        val m = ProtoMessage.parse(Screenshots.request())
        assertEquals(2, m.int(1))
        assertEquals(108, m.int(2))
        assertEquals(setOf(1, 2), m.fieldNumbers.toSet())
    }

    @Test
    fun `answers only the band's question about saving pictures`() {
        fun query(code: Int) = Incoming.parse(2, 112, byteArrayOf(8, 2, 0x10, 112, 0x22, 5, 0xEA.toByte(), 2, 2, 8, code.toByte()))
        assertEquals(Incoming.ScreenshotPermissionQuery, query(2))
        assertEquals(null, query(1), "Do Not Disturb")
        val body = ProtoMessage.parse(Screenshots.permissionGranted()).bytes(4)
        assertContentEquals(byteArrayOf(0xD2.toByte(), 4, 6, 0x0A, 4, 8, 2, 0x10, 0), body)
    }

    @Test
    fun `puts a screenshot together, more than 255 segments included`() {
        val a = ScreenshotAssembler()
        val parts = segments(whole(), size = 2)
        assertEquals(ScreenshotAssembler.Result.Progress(1, parts.size), a.feed(parts.first()))
        val done = assertIs<ScreenshotAssembler.Result.Complete>(parts.drop(1).map(a::feed).last())
        assertEquals("shot/1.png", done.screenshot.name)
        assertContentEquals(png, done.screenshot.png)
    }

    @Test
    fun `a missing segment drops the picture and the next one still works`() {
        val a = ScreenshotAssembler()
        val parts = segments(whole())
        a.feed(parts[0])
        assertIs<ScreenshotAssembler.Result.Error>(a.feed(parts[2]))
        assertIs<ScreenshotAssembler.Result.Error>(a.feed(parts[1]), "the rest of a dropped picture isn't used")
        assertIs<ScreenshotAssembler.Result.Complete>(parts.map(a::feed).last())
    }

    @Test
    fun `refuses damaged data, other images and other bulk data`() {
        val a = ScreenshotAssembler()
        val damaged = whole().also { it[60] = (it[60] + 1).toByte() }
        assertEquals(ScreenshotAssembler.Result.Error("bad checksum"), segments(damaged).map(a::feed).last())
        assertEquals(ScreenshotAssembler.Result.Error("not a PNG"), segments(whole(ByteArray(300))).map(a::feed).last())
        assertEquals(ScreenshotAssembler.Result.Error("too short"), segments(byteArrayOf(200.toByte(), 1, 2)).map(a::feed).last())
        assertEquals(ScreenshotAssembler.Result.NotScreenshot, a.feed(byteArrayOf(0, 0x10, 1, 0, 1, 0, 7)))
        assertEquals(ScreenshotAssembler.Result.NotScreenshot, a.feed(byteArrayOf(0)))
    }
}
