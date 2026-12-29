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
import java.nio.file.Files
import kotlin.math.ceil

/** What a report says, in the order in which it is read: in the app before it's shared, and then on its pages. */
internal class Report(val title: String, val period: String, val about: List<String>, val parts: List<Part>) {
    /** Lines under a [title]. A part to be kept [whole] isn't begun at the foot of a page that hasn't room for all of it, and what is [fine] is in small letters. */
    class Part(val title: String, val lines: List<Line>, val whole: Boolean = false, val fine: Boolean = false)

    /**
     * A [text], said of a day or of a measure where [of] names one. In small letters, a [note] on that name stands under it and what [more] there is to say under
     * the text. A [drawing] stands at the end of the line. A text that is a [figure] is bold: by itself, one that something is said about.
     */
    class Line(
        val text: String,
        val of: String? = null,
        val note: String? = null,
        val more: String? = null,
        val drawing: Drawing? = null,
        val figure: Boolean = more != null || drawing != null,
    )

    /** Something that is drawn from its upper left corner on, so many points wide and high. On the page alone: the words beside it say what there is to it. */
    class Drawing(val width: Int, val height: Int, val draw: (Canvas) -> Unit)

    /** Its PDF in [dir], under a name of its own that begins with [name]. Nothing is left there when it can't be written. */
    fun pdf(context: Context, dir: File, name: String): File {
        Files.createDirectories(dir.toPath())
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

    /** One drawing in its place. */
    class Picture(val drawing: Report.Drawing, val left: Int, val top: Int)

    class Page(val texts: List<Text>, val pictures: List<Picture> = emptyList())

    /** A text in its row, so much from the left and from the top of it. */
    private class Cell(val text: StaticLayout, val left: Int = 0, val top: Int = 0)

    /** What stands side by side, [before] points under the row above, with a [drawing] at the end of it. One that [stays] is on the page of the next. */
    private class Row(val cells: List<Cell>, val before: Int, val stays: Boolean, val drawing: Report.Drawing? = null) {
        val height = maxOf(cells.maxOf { it.top + it.text.height }, drawing?.height ?: 0)
    }

    private val green = Color.rgb(25, 66, 62)
    private val big = paint(23f, green, bold = true)
    private val heading = paint(15f, green, bold = true)
    private val name = paint(11f, green)
    private val fineName = paint(9f, green)
    private val figure = paint(12f, Color.rgb(26, 37, 32), bold = true)
    private val body = paint(11f, Color.DKGRAY)
    private val small = paint(9f, Color.DKGRAY)

    val pages: List<Page>

    init {
        val rows = rows(report)
        val filled = mutableListOf(mutableListOf<Text>())
        val pictures = mutableListOf(mutableListOf<Picture>())
        var y = FIRST_TOP
        fun turn() {
            filled += mutableListOf<Text>()
            pictures += mutableListOf<Picture>()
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
                row.cells.forEach { cell -> filled.last() += Text(cell.text, MARGIN + cell.left, y + cell.top) }
                row.drawing?.let { pictures.last() += Picture(it, WIDTH - MARGIN - it.width, y) }
                y += row.height
            }
            next = last + 1
        }
        pages = filled.mapIndexed { i, texts ->
            Page(
                buildList {
                    if (i > 0) add(Text(text("${report.title}\u00A0· ${report.period}", small), MARGIN, EDGE))
                    addAll(texts)
                    if (filled.size > 1) {
                        val place = number(i + 1, filled.size)
                        val foot = text(place, small, wide(place, small))
                        add(Text(foot, WIDTH - MARGIN - foot.width, HEIGHT - EDGE - foot.height))
                    }
                },
                pictures[i],
            )
        }
    }

    private fun rows(report: Report): List<Row> = buildList {
        add(Row(listOf(Cell(text(report.title, big))), before = 0, stays = true))
        (listOf(report.period) + report.about).forEach { add(Row(listOf(Cell(text(it, body))), before = 4, stays = false)) }
        // The names of a part have a column of their own, so that what is said of each begins at the same place. Where there are drawings it is the same in all parts.
        fun names(part: Report.Part) = part.lines.filter { it.of != null }.maxOfOrNull { maxOf(wide(it.of.orEmpty(), if (part.fine) fineName else name), wide(it.note.orEmpty(), small)) } ?: 0
        fun drawn(part: Report.Part) = part.lines.maxOfOrNull { it.drawing?.width ?: 0 } ?: 0
        val beside = report.parts.filter { drawn(it) > 0 }.maxOfOrNull(::names)?.coerceAtMost(NAMES_BESIDE) ?: 0
        report.parts.forEach { part ->
            val names = if (drawn(part) > 0) beside else names(part).coerceAtMost(NAMES)
            // Lines that are themselves of several need more between them.
            val between = if (part.lines.any { it.note != null || it.more != null || it.drawing != null }) 9 else if (part.fine) 5 else 3
            val lines = part.lines.mapIndexed { i, line ->
                // A sentence over what it is of isn't left behind by it, as a title isn't.
                val leads = i == 0 && line.of == null && part.lines.getOrNull(1)?.of != null
                row(line, names, drawn(part), part.fine, before = if (i > 0) between else 6, stays = leads)
            }
            val all = listOf(Row(listOf(Cell(text(part.title, heading))), before = 18, stays = lines.isNotEmpty())) + lines
            // One longer than a page can't be kept on one.
            val whole = part.whole && all.sumOf { it.before + it.height } <= BOTTOM - TOP
            all.forEachIndexed { i, row -> add(Row(row.cells, row.before, if (i == all.lastIndex) false else whole || row.stays, row.drawing)) }
        }
    }

    /** One [line] of a part whose names are [names] wide and whose drawings are [drawn] wide. */
    private fun row(line: Report.Line, names: Int, drawn: Int, fine: Boolean, before: Int, stays: Boolean): Row {
        val cells = mutableListOf<Cell>()
        fun column(left: Int, width: Int, large: Pair<String, TextPaint>, under: String?) {
            val first = text(large.first, large.second, width)
            cells += Cell(first, left)
            under?.let { cells += Cell(text(it, small, width), left, first.height + 1) }
        }
        val from = if (line.of != null) names + GAP else 0
        line.of?.let { column(0, names, it to if (fine) fineName else name, line.note) }
        // A sentence that nothing stands beside has the whole line.
        val to = if (line.of != null && drawn > 0) LINE - drawn - GAP else LINE
        column(from, to - from, line.text to if (fine) small else if (line.figure) figure else body, line.more)
        return Row(cells, before, stays, line.drawing)
    }

    /** Draws a [page] of [pages]. */
    fun draw(page: Int, canvas: Canvas) {
        fun at(left: Int, top: Int, draw: (Canvas) -> Unit) {
            canvas.save()
            canvas.translate(left.toFloat(), top.toFloat())
            draw(canvas)
            canvas.restore()
        }
        pages[page].texts.forEach { at(it.left, it.top, it.layout::draw) }
        pages[page].pictures.forEach { at(it.left, it.top, it.drawing.draw) }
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

        /** The widest column of names: more than half of the line is for what is said of them. Beside a drawing there is less room for both. */
        const val NAMES = LINE * 2 / 5
        const val NAMES_BESIDE = 150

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
