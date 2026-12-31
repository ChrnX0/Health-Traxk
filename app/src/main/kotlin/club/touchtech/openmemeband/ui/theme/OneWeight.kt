package club.touchtech.openmemeband.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT
import androidx.annotation.FontRes
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * One [weight] of the letters in a [file] that has all of them. Compose's own `Font` won't do: with Android's "bold text" on, each text asks for a heavier
 * weight and that `Font` then adds the same once more to what it draws, so that every text came out the heaviest, and stayed so after "bold text" was off.
 */
internal class OneWeight(@param:FontRes val file: Int, override val weight: FontWeight) :
    AndroidFont(FontLoadingStrategy.Blocking, FromTheApp, FontVariation.Settings(FontVariation.weight(weight.weight))) {
    override val style: FontStyle get() = FontStyle.Normal
}

/** How wide the letters are, of 100: at its full width Instrument Sans tore words that had fitted their place. A file without this axis ignores it. */
internal const val WIDTH = 96

private object FromTheApp : AndroidFont.TypefaceLoader {
    /** The files as they are, unpacked once for all of their weights. */
    private val files = ConcurrentHashMap<Int, ByteBuffer>()

    override fun loadBlocking(context: Context, font: AndroidFont): Typeface {
        val file = files.computeIfAbsent((font as OneWeight).file) { Font.Builder(context.resources, it).build().buffer }
        val weight = font.weight.weight
        val letters = Font.Builder(file).setWeight(weight).setSlant(FONT_SLANT_UPRIGHT).setFontVariationSettings("'wght' $weight, 'wdth' $WIDTH").build()
        // The style is for the signs that the file lacks, as the arrow: Android draws them with letters of its own, of this weight.
        return Typeface.CustomFallbackBuilder(FontFamily.Builder(letters).build()).setStyle(letters.style).build()
    }

    override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface = loadBlocking(context, font)
}
