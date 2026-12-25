package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.features.FaceAlign
import club.touchtech.openmemeband.protocol.features.FaceImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The letters of a watch face, drawn by Android. What is put together with them is tested in `PhotoFaceTest`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FaceFontTest {
    private val letters = FaceFont(RuntimeEnvironment.getApplication())

    /** The columns and the lines where something can be seen. */
    private class Ink(image: FaceImage) {
        private val seen = image.argb.indices.filter { image.argb[it] ushr 24 >= 128 }
        val columns = seen.minOf { it % image.width }..seen.maxOf { it % image.width }
        val lines = seen.minOf { it / image.width }..seen.maxOf { it / image.width }
        val height = lines.last - lines.first + 1
    }

    private fun draw(text: String, size: Int, align: FaceAlign = FaceAlign.CENTRE, width: Int = letters.width(text, size) + 40) =
        letters.draw(text, size, width, size + 60, size + 30, align)

    @Test
    fun `figures and capitals are as tall as they are asked to be, and stand on the line`() {
        for (size in listOf(18, 34, 72, 120)) for (text in listOf("1", "4", "7", "H")) {
            val ink = Ink(draw(text, size))
            // Each figure has its own height, within some points in a hundred.
            val about = 1 + size / 50
            assertTrue("$text of $size is ${ink.height} tall", ink.height in size - about..size + about)
            assertTrue("$text of $size ends at ${ink.lines.last}", ink.lines.last in size + 28..size + 30)
        }
    }

    @Test
    fun `nothing is cut in a picture as wide as the text`() {
        for (size in listOf(18, 34, 120)) for (text in listOf("0", "7", "qui", "dez", " passos", "%", "–", ":")) {
            fun weight(image: FaceImage) = image.argb.sumOf { it ushr 24 }
            val tight = weight(draw(text, size, FaceAlign.LEFT, width = letters.width(text, size)))
            val free = weight(draw(text, size, FaceAlign.CENTRE))
            assertTrue("$text of $size: $tight of $free", tight in free * 98 / 100..free * 102 / 100)
        }
    }

    @Test
    fun `it leans on the side that is asked for`() {
        val left = Ink(draw("seg", 18, FaceAlign.LEFT, 100)).columns
        val right = Ink(draw("seg", 18, FaceAlign.RIGHT, 100)).columns
        val middle = Ink(draw("seg", 18, FaceAlign.CENTRE, 100)).columns
        assertTrue("$left", left.first <= 3 && left.last < 60)
        assertTrue("$right", right.last >= 96 && right.first > 40)
        assertTrue("$middle", (middle.first + middle.last) / 2 in 48..51 && middle.first > 20)
    }

    @Test
    fun `it is white, with nothing around`() {
        val image = draw("8", 72)
        assertEquals(0, image.argb[0])
        assertTrue(image.argb.filter { it ushr 24 == 255 }.let { solid -> solid.size > 300 && solid.all { it == -1 } })
    }

    @Test
    fun `a wider text takes more room, and so does a bigger one`() {
        assertTrue(letters.width("quarta", 18) > letters.width("qua", 18))
        assertEquals(4.0, letters.width("08", 120) / letters.width("08", 30).toDouble(), 0.2)
    }
}
