package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.setContent
import androidx.annotation.FontRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.sp
import androidx.core.graphics.get
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Bricolage
import club.touchtech.openmemeband.ui.theme.Nunito
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Android's own "bold text", in its settings of accessibility, asks every app for letters 300 heavier. The wider a text is, the heavier its letters are. */
class BoldTextTest : RealApp() {
    /** How wide [weight] is in the letters' own file: Compose has no part in it. */
    private fun inTheFile(@FontRes file: Int, weight: Int) = Paint().run {
        typeface = app.resources.getFont(file)
        textSize = SIZE * activity.resources.displayMetrics.density
        fontVariationSettings = "'wght' $weight"
        measureText(WORDS).roundToInt()
    }

    /** How wide the app draws a text that asks for each of the [weights]. */
    private fun drawn(family: FontFamily, weights: List<Int>): List<Int> {
        val widths = sortedMapOf<Int, Int>()
        activity.setContent {
            Column {
                for (weight in weights) BasicText(WORDS, style = TextStyle(fontFamily = family, fontWeight = FontWeight(weight), fontSize = SIZE.sp), softWrap = false, onTextLayout = { widths[weight] = it.getLineRight(0).roundToInt() })
            }
        }
        settle(300)
        return weights.map(widths::getValue)
    }

    @Test
    fun `with Android's bold text each weight is one step heavier, not all of them the heaviest`() {
        open(bold = true)
        assertEquals("letters", listOf(800, 900, 1000).map { inTheFile(R.font.nunito, it) }, drawn(Nunito, listOf(500, 600, 700)))
        // The heaviest that these have.
        assertEquals("figures", listOf(700, 800, 800).map { inTheFile(R.font.bricolage_grotesque, it) }, drawn(Bricolage, listOf(400, 600, 700)))
    }

    @Test
    fun `once bold text is off the letters are the usual ones again`() {
        for (bold in listOf(true, false)) {
            if (bold) open(bold = true) else {
                dropScreen()
                open()
            }
            drawn(Nunito, USUAL)
        }
        assertEquals(USUAL.map { inTheFile(R.font.nunito, it) }, drawn(Nunito, USUAL))
    }

    /** The file has no arrow: Android draws it with letters of its own. */
    @Test
    fun `an arrow is as heavy as the words beside it`() {
        open()
        val (light, heavy) = listOf(400, 700).map { weight ->
            val drawn = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            Canvas(drawn).drawText("→", 20f, 140f, Paint().apply {
                typeface = createFontFamilyResolver(app).resolve(Nunito, FontWeight(weight)).value as Typeface
                textSize = 150f
            })
            (0 until 200 * 200).count { Color.alpha(drawn[it % 200, it / 200]) > 127 }
        }
        assertTrue("$light, $heavy", light > 0 && heavy > light * 1.2)
    }

    private companion object {
        const val WORDS = "Treinar, descansar e dormir"
        const val SIZE = 24
        val USUAL = listOf(400, 500, 600, 700, 800, 900)
    }
}
