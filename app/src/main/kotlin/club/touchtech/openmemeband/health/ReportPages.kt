package club.touchtech.openmemeband.health

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.drawn
import java.io.File
import java.io.OutputStream
import kotlin.math.ceil

/** What a report says, in the order in which it is read: in the app before it's shared, and then on its pages. */
internal class Report(val title: String, val period: String, val about: List<String>, val parts: List<Part>) {
    /** Lines under a [title]. A part to be kept [whole] isn't begun at the foot of a page that hasn't room for all of it. */
    class Part(val title: String, val lines: List<Line>, val whole: Boolean = false)

    /** A [text], said of a day or of a measure where [of] names one. */
    class Line(val text: String, val of: String? = null)

    /** Its PDF in [dir], under a name of its own that begins with [name]. Nothing is left there when it can't be written. */
    fun pdf(context: Context, dir: File, name: String): File {
        check(dir.isDirectory || dir.mkdirs()) { "Unable to create the report's folder" }
        val file = File.createTempFile(name, ".pdf", dir)
        try {
            val pages = ReportPages(this) { page, of -> context.getString(R.string.traxk_pdf_page, page, of) }
            file.drawn { out ->
                pages.writeTo(out)
                true
            }
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
        return file
    }
}

/**
 * A [report] on A4 pages, in points. Everything is laid out before the first page is drawn: only then does each know of how many it is, and a test can
 * look at them without a PDF. No text is parted between two pages, and a title is on the page of its first line.
 */
internal class ReportPages(report: Report, number: (page: Int, of: Int) -> String) {
    /** One text in its place. */
    class Text(val layout: StaticLayout, val left: Int, val top: Int) {
        val words get() = layout.text.toString()
        val right get() = left + layout.width
        val bottom get() = top + layout.height
    }

    class Page(val texts: List<Text>)

    /** What stands side by side, each at so much from the left, [before] points under the row above. One that [stays] is on the page of the next. */
    private class Row(val texts: List<Pair<StaticLayout, Int>>, val before: Int, val stays: Boolean) {
        val height = texts.maxOf { (text, _) -> text.height }
    }

    private val green = Color.rgb(25, 66, 62)
    private val big = paint(23f, green, bold = true)
    private val heading = paint(15f, green, bold = true)
    private val name = paint(11f, green)
    private val body = paint(11f, Color.DKGRAY)
    private val small = paint(9f, Color.DKGRAY)

    val pages: List<Page>

    init {
        val rows = rows(report)
        val filled = mutableListOf(mutableListOf<Text>())
        var y = FIRST_TOP
        fun turn() {
            filled += mutableListOf<Text>()
            y = TOP
        }
        var next = 0
        while (next < rows.size) {
            var last = next
            while (rows[last].stays && last < rows.lastIndex) last++
            val together = rows.subList(next, last + 1)
            if (filled.last().isNotEmpty() && y + together.sumOf { it.before + it.height } > BOTTOM) turn()
            together.forEach { row ->
                if (filled.last().isNotEmpty()) y += row.before
                row.texts.forEach { (text, left) -> filled.last() += Text(text, MARGIN + left, y) }
                y += row.height
            }
            next = last + 1
        }
        pages = filled.mapIndexed { i, texts ->
            Page(buildList {
                if (i > 0) add(Text(text("${report.title}\u00A0· ${report.period}", small), MARGIN, EDGE))
                addAll(texts)
                if (filled.size > 1) {
                    val place = number(i + 1, filled.size)
                    val foot = text(place, small, wide(place, small))
                    add(Text(foot, WIDTH - MARGIN - foot.width, HEIGHT - EDGE - foot.height))
                }
            })
        }
    }

    private fun rows(report: Report): List<Row> = buildList {
        add(Row(listOf(text(report.title, big) to 0), before = 0, stays = true))
        (listOf(report.period) + report.about).forEach { add(Row(listOf(text(it, body) to 0), before = 4, stays = false)) }
        report.parts.forEach { part ->
            // The names of a part have a column of their own, so that what is said of each begins at the same place.
            val names = part.lines.mapNotNull { it.of }.maxOfOrNull { wide(it, name) }?.coerceAtMost(NAMES) ?: 0
            val lines = part.lines.mapIndexed { i, line ->
                val before = if (i > 0) 3 else 6
                val said = line.of?.let { text(line.text, body, LINE - names - GAP) to names + GAP } ?: (text(line.text, body) to 0)
                Row(listOfNotNull(line.of?.let { text(it, name, names) to 0 }, said), before, stays = false)
            }
            val all = listOf(Row(listOf(text(part.title, heading) to 0), before = 18, stays = lines.isNotEmpty())) + lines
            // One longer than a page can't be kept on one.
            val whole = part.whole && all.sumOf { it.before + it.height } <= BOTTOM - TOP
            all.forEachIndexed { i, row -> add(Row(row.texts, row.before, if (i == all.lastIndex) false else whole || row.stays)) }
        }
    }

    /** Draws a [page] of [pages]. */
    fun draw(page: Int, canvas: Canvas) = pages[page].texts.forEach { text ->
        canvas.save()
        canvas.translate(text.left.toFloat(), text.top.toFloat())
        text.layout.draw(canvas)
        canvas.restore()
    }

    fun writeTo(out: OutputStream) {
        val document = PdfDocument()
        try {
            pages.indices.forEach { i ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, i + 1).create())
                draw(i, page.canvas)
                document.finishPage(page)
            }
            document.writeTo(out)
        } finally {
            document.close()
        }
    }

    private companion object {
        const val WIDTH = 595
        const val HEIGHT = 842
        const val MARGIN = 44
        const val EDGE = 28
        const val LINE = WIDTH - 2 * MARGIN
        const val FIRST_TOP = 36
        const val TOP = 56
        const val BOTTOM = 785
        const val GAP = 12

        /** The widest column of names: more than half of the line is for what is said of them. */
        const val NAMES = LINE * 2 / 5

        /** Each letter where the font puts it. Without the last two flags Android puts it at a whole point, which shows at these sizes. */
        fun paint(size: Float, ink: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = ink
            textSize = size
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

        fun wide(text: String, paint: TextPaint) = ceil(Layout.getDesiredWidth(text, paint)).toInt()

        fun text(text: String, paint: TextPaint, width: Int = LINE): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setIncludePad(false).build()
    }
}
