package club.touchtech.openmemeband.health

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Layout
import android.text.TextPaint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How a report falls on its pages. Robolectric can't write a PDF, so this looks at what the pages are drawn from. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReportPagesTest {
    private val title = "Health-Traxk | Relatório de saúde"
    private val period = "Período: 25 de nov. de 2026 a 24 de dez. de 2026"

    private fun night(n: Int) = Report.Line("7h 26m", of = "Noite ${n + 1}")

    /** Two lines on the page. */
    private fun run(n: Int) = Report.Line(
        "Corrida ao ar livre\u00A0· 50\u00A0min\u00A0· 8,25\u00A0km\u00A0· média de 127\u00A0bpm\u00A0· máxima de 151\u00A0bpm\u00A0· 623\u00A0kcal\u00A0· sozinho",
        of = "${n + 1}º treino, em dezembro",
    )

    private fun pages(vararg parts: Report.Part) =
        ReportPages(Report(title, period, listOf("Isto não é diagnóstico."), parts.toList())) { page, of -> "$page de $of" }

    private fun words(page: ReportPages.Page) = page.texts.map { it.words }

    /** What a page says besides its own number and the report that it belongs to. */
    private fun told(pages: ReportPages) = pages.pages.flatMapIndexed { i, page ->
        words(page).filter { it != "${i + 1} de ${pages.pages.size}" && !(i > 0 && it.startsWith(title)) }
    }

    private fun Report.Part.words() = listOf(title) + lines.flatMap { listOfNotNull(it.of, it.text) }

    private val sleep = Report.Part("Sono", List(60, ::night))
    private val workouts = Report.Part("Treinos", List(40, ::run))

    @Test
    fun `everything is told once and in its order`() {
        assertEquals(listOf(title, period, "Isto não é diagnóstico.") + sleep.words() + workouts.words(), told(pages(sleep, workouts)))
    }

    @Test
    fun `nothing is parted between two pages, over another text or past the margins`() {
        val pages = pages(sleep, workouts)
        assertTrue("${pages.pages.size}", pages.pages.size > 2)
        pages.pages.forEachIndexed { i, page ->
            page.texts.forEach { t ->
                assertTrue("page ${i + 1}: ${t.words}, ${t.left}..${t.right}, ${t.top}..${t.bottom}", t.left >= 44 && t.right <= 595 - 44 && t.top >= 28 && t.bottom <= 842 - 28)
            }
            page.texts.forEachIndexed { n, a ->
                page.texts.drop(n + 1).forEach { b ->
                    assertTrue("page ${i + 1}: '${a.words}' over '${b.words}'", a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top)
                }
            }
        }
    }

    /** As many nights before it as it takes to put the title in every place of a page. */
    @Test
    fun `a title is on the page of its first line`() {
        for (nights in 1..70) {
            val pages = pages(Report.Part("Sono", List(nights, ::night)), Report.Part("Treinos", List(3, ::run))).pages
            val page = pages.single { "Treinos" in words(it) }
            assertTrue("after $nights nights: ${words(page).takeLast(3)}", "1º treino, em dezembro" in words(page))
        }
    }

    @Test
    fun `a day and what is said of it are side by side`() {
        val page = pages(sleep).pages.first()
        val day = page.texts.single { it.words == "Noite 1" }
        val said = page.texts.first { it.words.startsWith("7h 26m") }
        assertEquals(day.top, said.top)
        assertTrue("${day.right} and ${said.left}", said.left >= day.right + 8)
        assertEquals("what is said begins in one column", 1, page.texts.filter { it.words.startsWith("7h 26m") }.map { it.left }.distinct().size)
    }

    @Test
    fun `a part that is kept whole goes to the next page with all its lines`() {
        val nights = Array(30) { n -> Report.Part("$n de dezembro", List(9) { Report.Line("Noite $n, linha $it") }, whole = true) }
        val pages = pages(*nights).pages
        assertTrue("${pages.size}", pages.size > 2)
        nights.forEach { part -> assertTrue(part.title, pages.any { page -> words(page).containsAll(part.words()) }) }
    }

    /** What a person writes may have more lines than a page. */
    @Test
    fun `a part longer than a page goes on in the next one, also when it's kept whole`() {
        for (whole in listOf(false, true)) {
            val long = Report.Part("Contexto", List(200) { Report.Line("Anotação ${it + 1}") }, whole)
            val pages = pages(sleep, long)
            assertEquals("whole: $whole", listOf(title, period, "Isto não é diagnóstico.") + sleep.words() + long.words(), told(pages))
            pages.pages.forEach { page -> assertTrue("whole: $whole", page.texts.all { it.bottom <= 842 - 28 }) }
        }
    }

    @Test
    fun `each page says which it is, of how many, and what report it belongs to`() {
        val pages = pages(sleep, workouts).pages
        pages.forEachIndexed { i, page ->
            assertTrue(words(page).toString(), "${i + 1} de ${pages.size}" in words(page))
            assertTrue(words(page).toString(), words(page).first().startsWith(title))
        }
        assertTrue("a page alone needs no number", pages(Report.Part("Sono", List(3, ::night))).pages.single().let { "1 de 1" !in words(it) })
    }

    @Test
    fun `the names of days leave at least half of the line to what is said of them`() {
        val long = Report.Part("Ocorrências", listOf(Report.Line("4 vezes em 3 dias", of = "Batimentos fora do ritmo durante a noite e também durante os cochilos da tarde"), night(0)))
        val page = pages(long).pages.single()
        val said = page.texts.single { it.words == "4 vezes em 3 dias" }
        assertTrue("${said.left}", said.left <= 595 / 2)
        assertTrue("the name goes on in the next line", page.texts.single { it.words.startsWith("Batimentos fora") }.let { it.bottom - it.top > (said.bottom - said.top) })
    }

    /** One number as the health as a whole has it: whose it is, how far its days go, and a drawing of them. */
    private fun measured(n: Int) = Report.Line(
        "7h ${10 + n}m", of = "Medida $n, de nome comprido o bastante para duas linhas", note = "Pulseira\u00A0· média de 28 noites",
        more = "Do menor ao maior: 5h 10m a 8h 40m, em 28 noites\nMudou 12 min para mais", drawing = Report.Drawing(150, 40) { it.drawRect(0f, 0f, 150f, 40f, Paint()) },
    )

    /** What stands under what: a name and its note at the left, the figure and what more there is to say in the middle, the drawing at the right. */
    @Test
    fun `a note is under its name, what more there is under the figure, and a drawing at the end of the line`() {
        val page = pages(Report.Part("Sono", listOf(Report.Line("Mudou. Dá para notar a diferença."), measured(1), Report.Line("6h 50m", of = "Outra")))).pages.single()
        fun at(words: String) = page.texts.single { it.words.startsWith(words) }
        val (name, note, figure, more) = listOf("Medida 1", "Pulseira", "7h 11m", "Do menor").map(::at)
        val picture = page.pictures.single()
        assertEquals("the name and its note", name.left to name.bottom + 1, note.left to note.top)
        assertEquals("the figure and what more there is", figure.left to figure.bottom + 1, more.left to more.top)
        assertEquals("all from one line on", listOf(name.top, name.top), listOf(figure.top, picture.top))
        assertEquals("the drawing at the margin", 595 - 44 - 150, picture.left)
        assertEquals("one column of figures", figure.left, at("6h 50m").left)
        assertEquals("a sentence by itself has the whole line", 595 - 2 * 44, at("Mudou. Dá").layout.width)
        assertTrue("a figure is bold also where nothing more is said of it", Report.Line("6h 50m", of = "Outra", figure = true).figure)
    }

    @Test
    fun `no text is under a drawing, and none of the drawings is parted between two pages`() {
        val pages = pages(Report.Part("Sono", List(60, ::measured)))
        assertEquals("all are there", 60, pages.pages.sumOf { it.pictures.size })
        assertTrue("${pages.pages.size}", pages.pages.size > 3)
        pages.pages.forEachIndexed { i, page ->
            page.pictures.forEach { p ->
                val right = p.left + p.drawing.width
                val bottom = p.top + p.drawing.height
                assertTrue("page ${i + 1}: $right, $bottom", right <= 595 - 44 && p.top >= 28 && bottom <= 842 - 28)
                page.texts.forEach { t -> assertTrue("page ${i + 1}: '${t.words}' under a drawing", t.right <= p.left || t.bottom <= p.top || t.top >= bottom) }
            }
            page.pictures.zipWithNext { a, b -> assertTrue("page ${i + 1}: one drawing over another", a.top + a.drawing.height < b.top) }
        }
    }

    /** Page after page of the same columns is read faster than one where each part begins its figures somewhere else. */
    @Test
    fun `where there are drawings the figures of all parts are in one column`() {
        val short = Report.Line("55 bpm", of = "Pulso", drawing = Report.Drawing(150, 40) {})
        val page = pages(Report.Part("Coração", listOf(short)), Report.Part("Sono", listOf(measured(1))), Report.Part("Treinos", listOf(night(0)))).pages.single()
        fun left(words: String) = page.texts.single { it.words == words }.left
        assertEquals(left("7h 11m"), left("55 bpm"))
        assertTrue("a part without one goes by its own names", left("7h 26m") < left("55 bpm"))
    }

    /** As many nights before it as it takes to put the title in every place of a page. */
    @Test
    fun `a sentence over the rows that it is of is on the page of the first of them`() {
        for (nights in 1..70) {
            val pages = pages(Report.Part("Sono", List(nights, ::night)), Report.Part("Treinos", listOf(Report.Line("Mudou em 4 semanas")) + List(3, ::run))).pages
            val page = pages.single { "Treinos" in words(it) }
            assertTrue("after $nights nights: ${words(page).takeLast(3)}", words(page).containsAll(listOf("Mudou em 4 semanas", "1º treino, em dezembro")))
        }
    }

    /** What stands behind the numbers is read by whoever looks for it: in small letters, its names too. */
    @Test
    fun `a part in small letters has them all alike`() {
        val how = Report.Part("Como é calculado", listOf(Report.Line("Cada número é a média das 4 semanas.", of = "Sono"), Report.Line("Uma frase sem nome.")), fine = true)
        val page = pages(sleep, how).pages.last()
        val texts = page.texts.filter { it.words in how.words().drop(1) }
        assertEquals(3, texts.size)
        assertEquals(listOf(9f), texts.map { it.layout.paint.textSize }.distinct())
        fun line(words: String) = texts.single { it.words == words }.let { it.top + it.layout.getLineBaseline(0) }
        assertEquals("on one line", line("Sono"), line("Cada número é a média das 4 semanas."))
    }

    /** On paper, or made larger on a screen, letters put at whole points stand too far apart. */
    @Test
    fun `letters stand as close as the font has them`() {
        pages(sleep, workouts).pages.first().texts.forEach { t ->
            val line = t.words.substring(0, t.layout.getLineEnd(0)).trimEnd()
            val large = TextPaint(t.layout.paint).apply { textSize *= 100 }
            assertEquals(line, Layout.getDesiredWidth(line, large) / 100, t.layout.getLineMax(0), 1f)
        }
    }

    @Test
    fun `what is laid out is drawn, in dark ink and inside the margins`() {
        val pages = pages(sleep, workouts)
        assertTrue("${pages.pages.size}", pages.pages.size > 2)
        pages.pages.forEachIndexed { i, page ->
            val picture = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)
            pages.draw(i, Canvas(picture).apply { drawColor(Color.WHITE) })
            val dots = IntArray(595 * 842).also { picture.getPixels(it, 0, 595, 0, 0, 595, 842) }
            fun ink(left: Int, top: Int, right: Int, bottom: Int) = (top until bottom).sumOf { y -> (left until right).count { x -> Color.luminance(dots[y * 595 + x]) < 0.4f } }
            page.texts.forEach { t -> assertTrue("page ${i + 1}: ${t.words}", ink(t.left, t.top, t.right, t.bottom) > 5) }
            assertEquals("page ${i + 1}, sides", 0, ink(0, 0, 44, 842) + ink(595 - 44, 0, 595, 842))
            assertEquals("page ${i + 1}, top and foot", 0, ink(0, 0, 595, 28) + ink(0, 842 - 28, 595, 842))
        }
    }
}
