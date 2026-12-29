package club.touchtech.openmemeband.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.Period.Companion.firstDayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The cards of Histórico are read one after the other, two of them side by side: what they have in common looks the same in all. */
class HistoryCardsTest : WholeTexts() {
    private val tiles = listOf("Passos", "Frequência em repouso", "Estresse", "Oxigênio no sangue")
    private val cards = listOf("Carga de treino · 7 dias", "Forma física", "Vitalidade · 7 dias", "VFC noturna", "Recuperação")
    private val pairs = listOf("Passos" to "Frequência em repouso", "Estresse" to "Oxigênio no sangue", "Tempo de recuperação" to "VO₂ máximo")

    /** Three weeks of days and nights with something to show on every card. */
    @Before
    fun threeWeeks() {
        atHour(22, 20)
        for (back in 0L..20L) {
            val day = today.minusDays(back)
            val start = at(23, 28, day.minusDays(1))
            put("sleep", "start" to start, "end_ts" to at(6, 16, day), "deep_min" to 80, "light_min" to 232, "rem_min" to 90, "awake_min" to 6, "is_nap" to 0)
            app.features.health.store.writableDatabase.execSQL(
                "INSERT INTO hrv (start, end_ts, tz, rmssd, windows, used, account) VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(start, at(6, 16, day), -10_800, 41.0 + back % 3, 80, 72, NightlyHrv.ACCOUNT),
            )
            put(
                "summaries", "ts" to at(0, day = day), "steps" to 6_300, "resting_hr" to 55 + back % 3, "avg_stress" to 31, "avg_spo2" to 96, "load_day" to 40 + back,
                "load_week" to 283, "load_level" to 2, "vitality_total" to 87, "recovery_hours" to 18, "updated_at" to at(22, day = day),
            )
        }
        app.features.health.store.writableDatabase.execSQL("INSERT INTO vo2max (ts, value, level) VALUES (?, ?, ?)", arrayOf<Any>(at(18, 50), 46, 4))
    }

    private fun history(size: Size = Size(1f)) {
        show(fontScale = size.fontScale, width = size.width)
        go(Tab.TRENDS)
        for (name in tiles + cards) assertExactly(name)
    }

    private val SemanticsNode.dp get() = boundsInRoot.let { r -> layoutInfo.density.density.let { Rect(r.left / it, r.top / it, r.right / it, r.bottom / it) } }

    /** The texts of the page in front with their places, in dp. */
    private fun drawn(): List<Pair<String, Rect>> = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && inWindow(it) }.map { words(it) to it.dp }

    /** The title of a card is written before the name of its chart is. */
    private fun title(name: String): Rect = drawn().first { it.first == name }.second

    /** The figure is the first thing under its title. */
    private fun figure(name: String): Pair<String, Rect> = title(name).let { t ->
        drawn().filter { (_, r) -> r.top >= t.bottom - 1 && r.left < t.right && r.right > t.left - 30 }.minBy { it.second.top }
    }

    private fun chartOf(name: String): Rect = nodes().first { n ->
        SemanticsActions.CustomActions in n.config && inWindow(n) && n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.replace('\u00a0', ' ') == name }
    }.dp

    @Test
    fun `the charts of two cards side by side are as wide as their cards`() {
        history()
        assertEquals(tiles.map { it to 0 }, tiles.map { it to (chartOf(it).width - chartOf("Estresse").width).toInt() })
    }

    /** What is drawn in [place], from its first to its last pixel that hasn't the colour of the card there. */
    private fun ink(place: Rect): Rect {
        val page = screen()
        val px = nodes().first().layoutInfo.density.density
        val ground = page.getPixel((place.left * px).toInt(), (place.top * px).toInt())
        val drawn = buildList {
            for (x in (place.left * px).toInt() until (place.right * px).toInt()) for (y in (place.top * px).toInt() until (place.bottom * px).toInt()) if (page.getPixel(x, y) != ground) add(x to y)
        }
        assertTrue("nothing is drawn in $place", drawn.isNotEmpty())
        return Rect(drawn.minOf { it.first } / px, drawn.minOf { it.second } / px, (drawn.maxOf { it.first } + 1) / px, (drawn.maxOf { it.second } + 1) / px)
    }

    /** Of two cards side by side the taller title counts for both: the next test. */
    @Test
    fun `a figure stands as far from its title on every card`() {
        history()
        val far = (cards.map { it to it } + pairs).associateWith { (one, other) -> figure(one).second.top - maxOf(title(one).bottom, title(other).bottom) }
        assertTrue("$far", far.values.max() - far.values.min() < 1)
    }

    /** One of them often has a title of two lines. */
    @Test
    fun `two cards side by side have their titles and their figures at one height`() {
        for (size in listOf(Size(1f), Size(1.15f))) {
            history(size)
            for ((one, other) in pairs) {
                val figures = figure(one).second.bottom - figure(other).second.bottom
                assertTrue("$size: the figures of '$one' and '$other' stand $figures dp apart", abs(figures) < 1)
                val (first, second) = listOf(one, other).map { name -> title(name).let { ink(Rect(it.left - 25, it.top - 2, it.left - 5, it.bottom + 2)).center.y } }
                assertTrue("$size: the icons of '$one' and '$other' stand ${first - second} dp apart", abs(first - second) < 2)
            }
            another()
        }
    }

    /** The word that says a figure was lower than the title beside it, and the "?" lower too and short of the edge where the chart ends. */
    @Test
    fun `the top of a card is one line, as wide as its chart`() {
        history()
        for (name in cards) {
            val title = title(name)
            val chart = chartOf(name)
            val about = ink(Rect(chart.right - 25, title.center.y - 13, chart.right + 14, title.center.y + 13))
            assertTrue("$name: the '?' ends ${chart.right - about.right} dp before the chart", abs(chart.right - about.right) < 2)
            assertTrue("$name: the '?' stands ${about.center.y - title.center.y} dp lower than the title", abs(about.center.y - title.center.y) < 1)
            for ((level, at) in drawn().filter { (_, r) -> r.left > title.right && r.top < title.bottom && r.bottom > title.top }) {
                assertTrue("$name: '$level' stands ${at.center.y - title.center.y} dp lower than the title", abs(at.center.y - title.center.y) < 1)
            }
        }
    }

    /** Beside another card there is no room for the "?" on the title's line, and it stands beside the figure. */
    @Test
    fun `a card that has its line to itself begins as the others do`() {
        val store = app.features.health.store.writableDatabase
        for ((name, other) in listOf("Tempo de recuperação" to "DELETE FROM vo2max", "VO₂ máximo" to "UPDATE summaries SET recovery_hours = NULL")) {
            store.delete("vo2max", null, null)
            store.execSQL("INSERT INTO vo2max (ts, value, level) VALUES (?, ?, ?)", arrayOf<Any>(at(18, 50), 46, 4))
            store.execSQL(other)
            history()
            val title = title(name)
            val about = nodes().first { inWindow(it) && it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("Sobre $name") }.dp
            // Where the title's line ends with the arrow to a page, the '?' ends the figure's.
            val line = if (name == "VO₂ máximo") figure(name).second else title
            assertEquals("$name: the '?' on its line", line.center.y, about.center.y, 1f)
            assertEquals("$name: the figure under the title", figure("Vitalidade · 7 dias").second.top - title("Vitalidade · 7 dias").bottom, figure(name).second.top - title.bottom, 1f)
            another()
        }
    }

    /** The card of [name], from edge to edge: the smallest part around its title that is a stop of its own. */
    private fun card(name: String): Rect = title(name).center.let { at ->
        nodes().filter { inWindow(it) && words(it) != name }.map { it.dp }.filter { at in it }.minBy { it.height }
    }

    /** One of two cards began its last text at the bottom, beside the middle of the other's, and two lines over one chart pushed it below the other. */
    @Test
    fun `two cards side by side have their charts and what follows at one height`() {
        for (size in listOf(Size(1f), Size(1.15f))) {
            history(size)
            for (period in listOf("Semana", "Mês")) {
                tap(period)
                settle(1500)
                for ((one, other) in pairs) {
                    if (one in tiles) assertEquals("$size, $period: the charts of '$one' and '$other'", chartOf(one).top, chartOf(other).top, 1f)
                    fun next(name: String): Rect {
                        val before = tiles.find { it == name }?.let { chartOf(it).bottom + 20 } ?: (figure(name).second.bottom - 1)
                        return drawn().map { it.second }.filter { it.top >= before && it.center in card(name) }.minBy { it.top }
                    }
                    assertEquals("$size, $period: what follows in '$one' and '$other'", next(one).top, next(other).top, 1f)
                }
            }
            another()
        }
    }

    /** The tiles of Hoje have one, and so have the rows of the other lists. Of these cards nothing told which of them a tap opens. */
    @Test
    fun `a card that opens a page ends the line of its title with an arrow`() {
        val night = "Sono · média por noite"
        val opening = listOf(night) + tiles + "VO₂ máximo"
        for (size in listOf(Size(1f), Size(1.5f))) {
            history(size)
            val all = listOf(night) + tiles + cards + pairs.last().toList()
            assertEquals("$size", opening, all.filter { name -> nodes().any { inWindow(it) && SemanticsActions.OnClick in it.config && title(name).center in it.dp } })
            for (name in opening) {
                val (title, card) = title(name) to card(name)
                val line = title.top + laid(name).run { getLineTop(0) + getLineBottom(0) } / 2 / nodes().first().layoutInfo.density.density
                // The title may reach up to 6 dp before the arrow, which begins 40 dp before the edge.
                val end = ink(Rect(card.right - 45, line - 14, card.right - 12, line + 14))
                assertEquals("$size: what ends the title of '$name'", listOf(24f, 24f), listOf(end.width, end.height).map { round(it) })
                assertTrue("$size: the arrow of '$name' ends ${card.right - end.right} dp before the edge", abs(card.right - end.right - 16) < 1)
                assertTrue("$size: the arrow of '$name' stands ${end.center.y - line} dp lower than the title", abs(end.center.y - line) < 1)
            }
            another()
        }
    }

    /** The taller of two cards says how tall both are. */
    @Test
    fun `a card ends with its last text`() {
        for (size in listOf(Size(1f), Size(2f))) {
            history(size)
            val left = pairs.flatMap { it.toList() }.associateWith { name -> card(name).let { card -> card.bottom - drawn().map { it.second }.filter { it.center in card }.maxOf { it.bottom } } }
            val empty = if (size.fontScale == 1f) pairs.associateWith { (one, other) -> minOf(left.getValue(one), left.getValue(other)) } else left
            assertEquals("$size: $left", emptyMap<Any, Float>(), empty.filterValues { abs(it - 16) > 1 })
            another()
        }
    }

    @Test
    fun `the unit beside a figure is of one size`() {
        history()
        val sizes = listOf("bpm", "ms", "ml/kg/min").associateWith { laid(it).layoutInput.style.fontSize }
        assertEquals("$sizes", 1, sizes.values.distinct().size)
    }

    /** What is written under the chart of [name]. */
    private fun daysUnder(name: String): List<String> = chartOf(name).let { chart ->
        drawn().filter { (_, r) -> r.top >= chart.bottom - 1 && r.top < chart.bottom + 8 && r.left >= chart.left - 1 && r.right <= chart.right + 1 }
            .sortedBy { it.second.left }.map { it.first }
    }

    private val week = (0L..6L).map { firstDayOfWeek().plus(it).getDisplayName(TextStyle.NARROW, Locale.forLanguageTag("pt-BR")) }

    /** The bars of a night have them; without them the others say which day it is only when they are touched. */
    @Test
    fun `under every chart are its days`() {
        history()
        for (name in tiles + cards) assertEquals(name, week, daysUnder(name))
        tap("Mês")
        settle(1500)
        for (name in tiles + cards) assertTrue("$name: ${daysUnder(name)}", daysUnder(name).size in 2..3 && daysUnder(name).all { it.first().isDigit() })
    }

    /** On the first day of a week, and of a month, three of them had none, beside the others with their one bar. */
    @Test
    fun `with one day in its period a card has its chart too`() {
        val (first, midnight) = at(0, day = Period.WEEK.startOf(today)) to at(0)
        app.features.health.store.writableDatabase.run {
            for ((table, time) in listOf("sleep" to "end_ts", "hrv" to "end_ts", "summaries" to "ts")) delete(table, "$time >= $first AND $time < $midnight", null)
            // The form goes on from the first load on, also through days without any.
            execSQL("UPDATE summaries SET load_day = NULL WHERE ts < $midnight")
        }
        history()
        for (name in tiles + cards) assertEquals(name, week, daysUnder(name))
    }
}
