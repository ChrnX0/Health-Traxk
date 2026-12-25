package club.touchtech.openmemeband.protocol.features

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue

/** Whether [FaceScene] draws like the band. The proof needs a face of the band's own, which is Xiaomi's and isn't in this repository. */
class FaceSceneTest {
    @Test
    fun `the clock of a built-in face comes out as in Xiaomi's own picture of it`() {
        val dir = System.getenv("OMB_BUILT_IN_FACES")
        assumeTrue(dir != null, "OMB_BUILT_IN_FACES has the faces taken out of the firmware")
        val scene = FaceScene(File(dir, "120917353510/resource.bin").readBytes())
        val styles = scene.records.filter { it.kind == 0 }.drop(1)
        assertEquals(5, styles.size)
        for (style in styles) {
            val picture = scene.picture(style.preview)
            // Xiaomi's picture was taken at 09:28.
            val drawn = scene.draw(style) { source -> mapOf(0x1108 to 9, 0x1110 to 28)[source] ?: 0 }
            val rows = 116..312
            val different = rows.sumOf { y -> (0 until 212).count { x -> far(drawn.argb[y * 212 + x], picture.argb[y * 212 + x]) } }
            assertEquals(0, different, "points of '${style.name}' that aren't as in the picture")
        }
    }

    private fun far(drawn: Int, picture: Int): Boolean {
        val alpha = picture ushr 24
        return listOf(0, 8, 16).any { abs(((drawn shr it) and 0xFF) - ((picture shr it) and 0xFF) * alpha / 255) > 40 }
    }
}
