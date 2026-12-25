package club.touchtech.openmemeband.protocol.features

import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PictureBlockTest {
    private fun back(block: ByteArray, at: Int = 0) = assertNotNull(FacePreview.decodeBlock(block, at))

    private fun u32(b: ByteArray, at: Int) = (0 until 4).sumOf { (b[at + it].toInt() and 0xFF) shl (8 * it) }

    /** Letters: one colour, from see-through to solid. */
    private fun letter(width: Int, height: Int, colour: Int) =
        FaceImage(width, height, IntArray(width * height) { i -> (minOf(255, (i % width) * 24) shl 24) or if (i % width == 0) 0x123456 else colour })

    @Test
    fun `a picture of few colours comes back as it was`() {
        val image = letter(30, 40, 0xFFE0A0)
        val again = back(PictureBlock.one(image))
        assertEquals(30 to 40, again.width to again.height)
        // Where nothing is seen, the colour doesn't matter and is left out.
        assertContentEquals(IntArray(image.argb.size) { if (image.argb[it] ushr 24 == 0) 0 else image.argb[it] }, again.argb)
    }

    @Test
    fun `flat pictures get small and photos stay as they are`() {
        val flat = PictureBlock.one(letter(100, 120, 0xFFFFFF))
        assertEquals(4, flat[1].toInt(), "packed")
        assertTrue(flat.size < 100 * 120 / 4, "${flat.size}")
        val photo = PictureBlock.one(photo(212, 520))
        assertEquals(0, photo[1].toInt(), "packed")
        assertEquals(12 + 1024 + 212 * 520, photo.size)
        assertEquals(photo.size - 12, u32(photo, 8))
    }

    /** A sky over the sea, with some grain: thousands of colours. */
    private fun photo(width: Int, height: Int) = FaceImage(
        width,
        height,
        IntArray(width * height) { i ->
            val x = i % width / width.toDouble()
            val y = i / width / height.toDouble()
            val grain = (i * 7919L % 13 - 6).toInt()
            val red = (60 + 170 * y + 20 * sin(6 * x)).toInt() + grain
            val green = (90 + 80 * x * (1 - y) + 40 * y).toInt() + grain
            val blue = (220 - 180 * y * y).toInt() + grain
            (0xFF shl 24) or (red.coerceIn(0, 255) shl 16) or (green.coerceIn(0, 255) shl 8) or blue.coerceIn(0, 255)
        },
    )

    @Test
    fun `a photo has only colours that the screen of the band can show`() {
        val again = back(PictureBlock.one(photo(212, 520)))
        val colours = again.argb.toSet()
        assertTrue(colours.size in 200..256, "${colours.size}")
        for (c in colours) {
            // 5 bits of red, 6 of green and 5 of blue, with the lower bits as a screen fills them in.
            fun full(shift: Int, bits: Int) = ((c shr shift) and 0xFF).let { it shr (8 - bits) }.let { (it shl (8 - bits)) or (it shr (2 * bits - 8)) }
            assertEquals(c, (0xFF shl 24) or (full(16, 5) shl 16) or (full(8, 6) shl 8) or full(0, 5))
        }
    }

    @Test
    fun `from a small distance a photo looks as it did`() {
        val photo = photo(212, 520)
        val again = back(PictureBlock.one(photo))
        // The eye sees the average of a few points.
        val side = 8
        var worst = 0.0
        for (top in 0 until 520 step side) for (left in 0..212 - side step side) for (shift in listOf(0, 8, 16)) {
            fun mean(image: FaceImage) = (0 until side * side).sumOf { (image.argb[(top + it / side) * 212 + left + it % side] shr shift) and 0xFF } / (side * side).toDouble()
            worst = maxOf(worst, abs(mean(photo) - mean(again)))
        }
        assertTrue(worst < 4, "$worst of 255 in the worst place")
    }

    @Test
    fun `the corners of a photo stay see-through`() {
        val photo = photo(60, 60)
        val cut = FaceImage(60, 60, IntArray(3600) { if (it % 60 + it / 60 < 20) 0 else photo.argb[it] })
        val again = back(PictureBlock.one(cut))
        for (i in cut.argb.indices) assertEquals(cut.argb[i] ushr 24, again.argb[i] ushr 24, "$i")
        val half = FaceImage(60, 60, IntArray(3600) { (photo.argb[it] and 0xFFFFFF) or 0x80000000.toInt() })
        assertFailsWith<IllegalArgumentException> { PictureBlock.one(half) }
    }

    @Test
    fun `a list has its pictures one after the other, each with its own colours`() {
        val letters = List(11) { letter(24, 30, 0x101010 * it) }
        val packed = PictureBlock.list(letters)
        assertEquals(listOf(0x10, 11, 4, 0, 24, 0, 30, 0), packed.take(8).map { it.toInt() and 0xFF })
        assertEquals(packed.size - 12, u32(packed, 8))
        val photos = List(3) { n -> photo(40, 50).let { p -> FaceImage(40, 50, IntArray(2000) { p.argb[it] xor (n * 0x3F3F3F) }) } }
        val plain = PictureBlock.list(photos)
        assertEquals(listOf(0x10, 3, 0, 0, 40, 0, 50, 0), plain.take(8).map { it.toInt() and 0xFF })
        assertEquals(12 + 3 * (1024 + 2000), plain.size)
        assertFailsWith<IllegalArgumentException> { PictureBlock.list(listOf(letters[0], photos[0])) }
        assertFailsWith<IllegalArgumentException> { PictureBlock.list(emptyList()) }
    }
}
