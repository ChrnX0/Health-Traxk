package club.touchtech.openmemeband.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.annotation.FontRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.FaceAlign
import club.touchtech.openmemeband.protocol.features.FaceImage
import club.touchtech.openmemeband.protocol.features.FaceLetters
import kotlin.math.ceil

/** The app's own letters on a watch face: those of its big numbers for the hour, and those of its texts for the rest. */
class FaceFont(context: Context) : FaceLetters {
    /** [share] is how tall a digit is when the text is one point big. */
    private class Font(val paint: Paint, val share: Float)

    private val tall = font(context, R.font.bricolage_grotesque, 700)
    private val small = font(context, R.font.nunito, 800)

    private fun font(context: Context, @FontRes id: Int, weight: Int): Font {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = context.resources.getFont(id)
            fontVariationSettings = "'wght' $weight"
            hinting = Paint.HINTING_OFF
            color = Color.WHITE
            textSize = MEASURED
        }
        return Font(paint, Rect().also { paint.getTextBounds("7", 0, 1, it) }.height() / MEASURED)
    }

    /** A text with digits [size] points tall, and what it takes to both sides of where it begins. */
    private inner class Text(val text: String, size: Int) {
        val paint = (if (size > SMALL) tall else small).let { font -> Paint(font.paint).apply { textSize = size / font.share } }
        private val ink = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
        val from = minOf(0f, ink.left.toFloat())
        val to = maxOf(paint.measureText(text), ink.right.toFloat())
    }

    override fun width(text: String, size: Int): Int = Text(text, size).let { ceil(it.to - it.from).toInt() }

    override fun draw(text: String, size: Int, width: Int, height: Int, base: Int, align: FaceAlign): FaceImage {
        val put = Text(text, size)
        val left = when (align) {
            FaceAlign.LEFT -> -put.from
            FaceAlign.CENTRE -> (width - put.to - put.from) / 2
            FaceAlign.RIGHT -> width - put.to
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(text, left, base.toFloat(), put.paint)
        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return FaceImage(width, height, argb)
    }

    private companion object {
        const val MEASURED = 1000f

        /** Up to this tall a text reads better in the letters of the app's texts. */
        const val SMALL = 24
    }
}
