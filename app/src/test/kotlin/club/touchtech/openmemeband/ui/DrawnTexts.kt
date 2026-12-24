package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import kotlin.math.abs

/**
 * A page that keeps each line of text drawn on it, those inside charts too, to tell afterwards which can't be read whole:
 * something covers a letter, a round corner cuts it, or two texts lie in one place.
 */
internal class DrawnTexts private constructor(private val page: Bitmap) : Canvas(page) {
    private class Line(val text: String, val x: Float, val y: Float, val paint: Paint, val matrix: Matrix) {
        /** Where its letters are on the page. */
        val box = RectF(Rect().also { paint.getTextBounds(text, 0, text.length, it) }).apply {
            offset(x, y)
            matrix.mapRect(this)
        }
    }

    private val lines = mutableListOf<Line>()

    @Suppress("DEPRECATION")
    private fun now() = Matrix().also(::getMatrix)

    private fun keep(text: CharSequence, x: Float, y: Float, paint: Paint) {
        if (text.isNotBlank()) lines += Line(text.toString(), x, y, Paint(paint), now())
    }

    override fun drawTextRun(text: CharSequence, start: Int, end: Int, contextStart: Int, contextEnd: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {
        keep(text.subSequence(start, end), x, y, paint)
        super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint)
    }

    override fun drawTextRun(text: CharArray, index: Int, count: Int, contextIndex: Int, contextCount: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {
        keep(String(text, index, count), x, y, paint)
        super.drawTextRun(text, index, count, contextIndex, contextCount, x, y, isRtl, paint)
    }

    override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
        keep(text.subSequence(start, end), x, y, paint)
        super.drawText(text, start, end, x, y, paint)
    }

    override fun drawText(text: String, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
        keep(text.substring(start, end), x, y, paint)
        super.drawText(text, start, end, x, y, paint)
    }

    /** A text of one line and one style. */
    override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
        keep(text, x, y, paint)
        super.drawText(text, x, y, paint)
    }

    override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: Paint) {
        keep(String(text, index, count), x, y, paint)
        super.drawText(text, index, count, x, y, paint)
    }

    /** The ground of a page: of the one behind it nothing is meant to be seen. */
    override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        val at = RectF(left, top, right, bottom).also { now().mapRect(it) }
        if (paint.alpha == 255 && at.width() >= page.width && at.height() >= page.height * 0.9f) lines.clear()
        super.drawRect(left, top, right, bottom, paint)
    }

    private fun unread(empty: Bitmap): List<String> {
        val covered = lines.filter { hidden(it, empty) > 0 }.map { "hides part of '${it.text}'" }
        val over = lines.flatMapIndexed { i, a ->
            lines.drop(i + 1).filter { b -> RectF(a.box).run { intersect(b.box) && width() >= 3 && height() >= 3 } }.map { b -> "draws '${a.text}' and '${b.text}' in one place" }
        }
        return (covered + over).map { it.replace('\u00a0', ' ') }.distinct()
    }

    /**
     * How many points of the letters of [line] aren't seen on the page: drawn again on an [empty] one, the same letters are solid there.
     * A letter halfway between two points takes one or the other, not always the same on the two pages: only what it has both ways counts.
     */
    private fun hidden(line: Line, empty: Bitmap): Int {
        val at = Rect().also { line.box.roundOut(it) }
        if (!at.intersect(0, 0, page.width, page.height)) return 0
        fun points(of: Bitmap) = IntArray(at.width() * at.height()).also { of.getPixels(it, 0, at.width(), at.left, at.top, at.width(), at.height()) }
        val seen = points(page)
        return (if (line.paint.letterSpacing == 0f) listOf(0) else EDGES).minOf { edge ->
            val letters = listOf(-HALFWAY, HALFWAY).map { aside ->
                Canvas(empty).run {
                    clipRect(at)
                    save()
                    setMatrix(line.matrix)
                    drawTextRun(line.text, 0, line.text.length, 0, line.text.length, line.x + aside, line.y, false, Paint(line.paint).apply { flags = flags or edge })
                    restore()
                    points(empty).also { drawColor(0, PorterDuff.Mode.CLEAR) }
                }
            }
            // Not where two see-through letters touch, which is darker.
            val solid = seen.indices.filter { letters.all { way -> abs(Color.alpha(way[it]) - line.paint.alpha) <= 2 } }
            // Text that lets its ground through, or is dimmed with all of its row, has another colour than its own: the one that most of it has.
            val own = line.paint.color.takeIf { ink -> solid.count { !far(seen[it], ink) } > solid.size / 20 }
            val ink = own ?: most(solid.map { seen[it] })
            val ground = most(seen.indices.filter { letters.all { way -> Color.alpha(way[it]) == 0 } }.map { seen[it] })
            if (ink == ground) solid.size else solid.count { far(seen[it], ink!!) }
        }
    }

    private fun most(colors: List<Int>): Int? = colors.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    private fun far(a: Int, b: Int) = maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b))) > 40

    companion object {
        /** Android trims the space between spaced letters at the start and at the end of a line, and doesn't say so to who draws a copy. */
        private val EDGES = listOf(0, Paint.TEXT_RUN_FLAG_LEFT_EDGE, Paint.TEXT_RUN_FLAG_RIGHT_EDGE, Paint.TEXT_RUN_FLAG_LEFT_EDGE or Paint.TEXT_RUN_FLAG_RIGHT_EDGE)

        /** Enough to send a letter that is halfway between two points to either of them, and leave all the others where they are. */
        private const val HALFWAY = 0.02f

        /** What can't be read whole in [window]. */
        fun unread(window: View): List<String> {
            val (page, empty) = List(2) { Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888) }
            return DrawnTexts(page).also(window::draw).unread(empty).also {
                page.recycle()
                empty.recycle()
            }
        }
    }
}
