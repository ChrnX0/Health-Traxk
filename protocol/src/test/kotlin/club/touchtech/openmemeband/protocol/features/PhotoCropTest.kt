package club.touchtech.openmemeband.protocol.features

import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PhotoCropTest {
    private val width = FaceDesign.WIDTH
    private val height = FaceDesign.HEIGHT

    /** A photo whose colour at each point is [colour]. */
    private class Photo(val width: Int, val height: Int, val colour: (x: Int, y: Int) -> Int) {
        /** The parts that were asked for. */
        val asked = ArrayList<List<Int>>()

        fun cut(crop: PhotoCrop): FaceImage = crop.cut(width, height) { x, y, w, h ->
            asked += listOf(x, y, w, h)
            assertTrue(x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= width && y + h <= height, "$x, $y, $w, $h of $width × $height")
            IntArray(w * h) { colour(x + it % w, y + it / w) }
        }
    }

    private fun grey(light: Int) = (0xFF shl 24) or (light shl 16) or (light shl 8) or light

    private fun assertArea(left: Double, top: Double, width: Double, height: Double, area: PhotoCrop.Area) {
        val told = "${area.left}, ${area.top}, ${area.width} × ${area.height}"
        assertTrue(listOf(left to area.left, top to area.top, width to area.width, height to area.height).all { (a, b) -> abs(a - b) < 1e-6 }, told)
    }

    @Test
    fun `a photo as big as the screen stays as it is`() {
        val photo = Photo(width, height) { x, y -> (0xFF shl 24) or (x shl 16) or (y % 256 shl 8) or ((x + y) % 256) }
        assertArrayEquals(IntArray(width * height) { photo.colour(it % width, it / width) }, photo.cut(PhotoCrop()).argb)
    }

    @Test
    fun `a photo fills the screen, and what is left over goes at both sides or at both ends`() {
        assertArea(1000 - 212.0, 0.0, 424.0, 1040.0, PhotoCrop().area(2000, 1040))
        assertArea(0.0, 1000 - 520.0, 424.0, 1040.0, PhotoCrop().area(424, 2000))
    }

    @Test
    fun `the photo reaches the edges of the screen, wherever its middle was put`() {
        assertArea(0.0, 0.0, 212.0, 520.0, PhotoCrop(x = 0.0, y = 0.0, zoom = 2.0).area(2000, 1040))
        assertArea(2000 - 212.0, 520.0, 212.0, 520.0, PhotoCrop(x = 1.0, y = 1.0, zoom = 2.0).area(2000, 1040))
        // Sizes that don't come out even, down to a photo of one point.
        for ((w, h) in listOf(1 to 1, 3 to 7, 333 to 777, 4001 to 13)) for (zoom in listOf(1.0, 1.7, 3.0)) for (at in listOf(0.0, 0.31, 1.0)) {
            val cut = Photo(w, h) { _, _ -> grey(90) }.cut(PhotoCrop(at, at, zoom))
            assertTrue(cut.width == width && cut.height == height && cut.argb.all { it == grey(90) }, "$w × $h")
        }
    }

    @Test
    fun `each point of a big photo made small counts`() {
        val stripes = Photo(4 * width, 4 * height) { x, _ -> grey(if (x % 2 == 0) 0 else 200) }.cut(PhotoCrop())
        // At the two sides there are fewer points to go by.
        assertTrue(stripes.argb.all { (it and 0xFF) in 90..110 }, "The stripes became ${stripes.argb.map { it and 0xFF }.distinct()}")
        assertEquals(grey(100), stripes.argb[260 * width + 106])
    }

    @Test
    fun `a small photo made big goes smoothly from one colour to the next`() {
        val row = Photo(width / 4, height / 4) { x, _ -> grey(4 * x) }.cut(PhotoCrop()).argb.take(width).map { it and 0xFF }
        assertTrue(row.zipWithNext().all { (a, b) -> b - a in 0..2 }, "$row")
        assertTrue(row.last() > 200)
    }

    @Test
    fun `only the part that is seen is read`() {
        val photo = Photo(2000, 1040) { _, _ -> grey(1) }
        photo.cut(PhotoCrop(zoom = 2.0))
        val (x, y, w, h) = photo.asked.single()
        assertTrue(x in 890..894 && y in 256..260 && w in 212..222 && h in 520..530, "$x, $y, $w × $h")
    }

    @Test
    fun `the photo goes with the finger, and stops at its edge`() {
        // The area is 424 points wide and all of the 1040 tall.
        val right = PhotoCrop().dragged(right = 0.5, down = 0.0, 2000, 1040)
        assertArea(1000 - 212.0 - 212, 0.0, 424.0, 1040.0, right.area(2000, 1040))
        // Nothing is owed for what went beyond the edge: the way back begins at once.
        val back = PhotoCrop().dragged(right = 50.0, down = 3.0, 2000, 1040).dragged(right = -0.25, down = 0.0, 2000, 1040)
        assertArea(106.0, 0.0, 424.0, 1040.0, back.area(2000, 1040))
    }

    @Test
    fun `closer keeps what is under the fingers there`() {
        val before = PhotoCrop(x = 0.4)
        val after = before.closer(2.0, atX = 0.25, atY = 0.75, 2000, 1040)
        fun under(crop: PhotoCrop) = crop.area(2000, 1040).let { it.left + 0.25 * it.width to it.top + 0.75 * it.height }
        assertEquals(2.0, after.zoom)
        assertEquals(under(before).first, under(after).first, 1e-6)
        assertEquals(under(before).second, under(after).second, 1e-6)
    }

    @Test
    fun `not farther than the whole photo, nor so close that a point of it is a block`() {
        assertEquals(1.0, PhotoCrop().closer(0.2, 0.5, 0.5, 2000, 1040).zoom)
        // Here the screen shows 1040 points in its height, and at most each becomes three.
        assertEquals(6.0, PhotoCrop().closer(100.0, 0.5, 0.5, 2000, 1040).zoom)
        // A photo that is too small already is shown whole.
        assertEquals(1.0, PhotoCrop().closer(2.0, 0.5, 0.5, 60, 60).zoom)
    }
}
