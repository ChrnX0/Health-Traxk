package club.touchtech.openmemeband.ui

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.bandsettings.Note
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.ChoiceRow
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.FigureWithNotes
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.TextWithAction
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.components.WideSegmented
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.theme.Bricolage
import club.touchtech.openmemeband.ui.theme.Nunito
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.today.HeroTile
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.OxygenHero
import club.touchtech.openmemeband.ui.today.StatCard
import club.touchtech.openmemeband.ui.today.TodaySyncCard
import club.touchtech.openmemeband.ui.trends.AnswerText
import club.touchtech.openmemeband.ui.trends.ComparisonOutcome
import club.touchtech.openmemeband.ui.trends.ComparisonResults
import club.touchtech.openmemeband.ui.trends.ProviderOutcome
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.workouts.CardHead
import club.touchtech.openmemeband.ui.workouts.StatGrid
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What makes room for whole words, each piece alone in a column that gets narrower. The pages that use them are in [WholeTexts] and [EveryScreenTest]. */
class RoomForWordsTest : RealApp() {
    override val drawsPages = false
    private var width by mutableStateOf(300.dp)

    private fun show(fontScale: Float = 1f, piece: @Composable () -> Unit) {
        open(fontScale = fontScale)
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { Box(Modifier.requiredWidth(width)) { piece() } } }
        settle(100)
    }

    private fun within(room: Dp) {
        width = room
        settle(100)
    }

    /** Where [text] is drawn, in dp, or null while it is left out. */
    private fun at(text: String): Rect? = parts().singleOrNull { words(it) == text && it.layoutInfo.isPlaced }?.boundsInRoot?.let { Rect(it.left / 2, it.top / 2, it.right / 2, it.bottom / 2) }

    /** The part of its size at which [text] is drawn. */
    private fun share(text: String): Float = nodes().single { words(it) == text }.let { it.boundsInRoot.height / it.size.height }

    @Test
    fun `a word wider than its line is drawn smaller, but never under the usual text size`() {
        val file = "umarquivocomumnomemuitocompridoesemespacos"
        var usual = 0f
        show(fontScale = 2f) {
            usual = with(LocalDensity.current) { 15.dp.toPx() / 15.sp.toPx() }
            Column { listOf("Monitoramento", "do sono", file).forEach { WholeText(it, Omb.text.rowTitle, Omb.colors.text) } }
        }
        within(180.dp)
        assertEquals(listOf("Monitoramento"), lines("Monitoramento"))
        assertTrue("${share("Monitoramento")}", share("Monitoramento") in usual + 0.01f..0.99f)
        assertTrue("${at("Monitoramento")}", at("Monitoramento")!!.right <= 180.5f)
        assertEquals(1f, share("do sono"), 0.001f)
        assertTrue("${lines(file)}", lines(file).size > 1)
        assertEquals(usual, share(file), 0.02f)
    }

    @Test
    fun `cells share a line only while each of their words is whole`() {
        val names = listOf("Respirar", "Sintoma", "Repouso agora", "Tudo")
        show { EvenColumns(most = 4, gap = 8.dp) { names.forEach { Text(it) } } }
        val columns = (400 downTo 80 step 10).map { room ->
            within(room.dp)
            assertEquals("in $room dp", emptyList<String>(), badTexts())
            val lines = names.map { at(it)!! }.groupBy { it.top }.values
            lines.forEach { line -> assertEquals("in $room dp, the cells of a line differ in height", 1, line.map { it.height }.distinct().size) }
            lines.first().size
        }
        // Never three and one alone under them.
        assertEquals(listOf(4, 2, 1), columns.distinct())
    }

    @Composable
    private fun Named(name: String, card: Modifier) = Box(card.padding(16.dp)) { TileTitle(R.drawable.ic_alarm, name, Omb.colors.primary, opens = true) }

    /** In Android's bold letters "Mostradores" had too little room beside its arrow, and nothing gave its card the line for itself. */
    @Test
    fun `two cards share a line only while the words of their names are whole`() {
        val names = listOf("Alarmes", "Mostradores e apps")
        for (size in listOf(1f, 1.15f)) {
            show(size) { AdaptiveCards({ Named(names[0], it) }, { Named(names[1], it) }) }
            val shared = (400 downTo 340 step 4).map { room ->
                within(room.dp)
                assertEquals("$size, in $room dp", emptyList<String>(), badTexts())
                names.map { at(it)!!.top }.distinct().size == 1
            }
            assertEquals("$size", listOf(true, false), shared.distinct())
        }
    }

    @Test
    fun `cells that stretch leave no empty place at the end of the last line`() {
        val names = listOf("Agendado", "Sempre", "Desligado")
        show { EvenColumns(most = 3, gap = 2.dp, stretch = true) { names.forEach { Text(it) } } }
        val lines = (400 downTo 80 step 10).map { room ->
            within(room.dp)
            val lines = names.map { at(it)!! }.groupBy { it.top }.values
            lines.forEach { line ->
                assertEquals("in $room dp", 0f, line.first().left, 0f)
                assertEquals("in $room dp", room.toFloat(), line.last().right, 1f)
            }
            lines.size
        }
        assertEquals(listOf(1, 2, 3), lines.distinct())
    }

    /** Beside "Excluir sessão", "Juntar com a sessão das 18:10" took two lines: two buttons of one line that looked like two kinds of button. */
    @Test
    fun `the ways out share a line only while the words of each fit in one`() {
        val ways = listOf("Juntar com a sessão das 18:10", "Excluir sessão")
        show { Ways { ways.forEach { WayOut(it) {} } } }
        val shared = (480 downTo 240 step 10).map { room ->
            within(room.dp)
            ways.forEach { assertEquals("in $room dp", listOf(it), lines(it)) }
            ways.map { at(it)!!.top }.distinct().size == 1
        }
        assertEquals(listOf(true, false), shared.distinct())
    }

    /** With large text the disc stood beside the middle of the texts, and "Detalhes" under them at the far end, where nothing else of the card is. */
    @Test
    fun `what the card of the connection offers stands under its texts, and its disc beside the first`() {
        show(fontScale = 1.5f) { TodaySyncCard(LinkState.Idle, ActivitySyncer.Status(), {}, {}, onDetails = {}) }
        within(352.dp)
        val (title, action) = listOf("Pulseira desconectada", "Detalhes").map { at(it)!! }
        assertEquals("$title and $action", title.left, action.left, 1f)
        assertTrue("$title and $action", action.top > title.bottom)
        val text = parts().single { words(it) == "Pulseira desconectada" && SemanticsActions.GetTextLayoutResult in it.config }
        assertTrue("the disc isn't beside the title", screen().iconBeside(text, wide = 46f).first <= text.boundsInRoot.top + 4)
    }

    /** The heart of "Frequência em repouso" stood between the two lines of its name, beside neither. */
    @Test
    fun `the icon of a name stands on the first of its lines`() {
        val name = "Frequência cardíaca média"
        val pieces = mapOf<String, @Composable () -> Unit>(
            "StatCard" to { StatCard(R.drawable.ic_add, name, "52 bpm") },
            "HeroTile" to { HeroTile(Omb.colors.waterContainer, Omb.colors.onWaterContainer, R.drawable.ic_add, name, "52", "", Modifier) },
            "OxygenHero" to { OxygenHero(name, 96, null, null) },
            "TileTitle" to { TileTitle(R.drawable.ic_add, name, Omb.colors.primary) },
            "CardHead" to { CardHead(name, "Hoje", R.drawable.ic_add) },
            "TabHeader" to { TabHeader("Hoje", name, R.drawable.ic_add) },
            "LegendItem" to { LegendItem(Omb.colors.primary, name) },
            "HintRow" to { HintRow(name, "Abrir") {} },
            "Note" to { Note(R.drawable.ic_add, name) },
        )
        val piece = mutableStateOf(pieces.values.first())
        show { piece.value() }
        within(150.dp)
        assertEquals("", pieces.mapNotNull { (where, drawn) ->
            piece.value = drawn
            settle(100)
            val text = parts().single { words(it) == name && SemanticsActions.GetTextLayoutResult in it.config }
            assertTrue("$where: ${lines(name)}", lines(name).size > 1)
            val far = screen().iconBeside(text).run { (first + last) / 2f - text.boundsInRoot.top } - laid(name).run { getLineTop(0) + getLineBottom(0) } / 2
            "$where: the icon stands ${far / 2} dp lower than the first line".takeIf { abs(far) > 3 }
        }.joinToString("\n"))
    }

    /** The box of the lowest one went under the average with large text, and its words still ended at the right, each beginning somewhere else. */
    @Test
    fun `the words of the lowest oxygen begin one under the other`() {
        val told = listOf("Mínima", "92%", "00:30 · dormindo")
        show { OxygenHero("Média do dia", 96, 92, told[2]) }
        for (room in listOf(344, 200)) {
            within(room.dp)
            assertEquals("in $room dp: ${told.map(::at)}", 1, told.map { at(it)!!.left }.distinct().size)
        }
    }

    /** "Frequência cardíaca média" takes two lines beside "Ritmo médio": its figure stood one line under the other. */
    @Test
    fun `figures side by side stand on one line, however many their names take`() {
        val cells = listOf("Ritmo médio" to "5:41 /km", "Frequência cardíaca média" to "−3 bpm", "Tempo" to "1h 12m", "Distância" to "+180 m")
        show { StatGrid(cells, 2, Omb.colors.textSecondary, Omb.colors.text, rowGap = 12.dp) }
        val lines = (400 downTo 200 step 10).flatMap { room ->
            within(room.dp)
            cells.chunked(2).map { line ->
                val names = line.map { at(it.first)!! }
                val figures = line.map { at(it.second)!! }
                assertEquals("in $room dp the names begin together", names[0].top, names[1].top, 0f)
                // Right under the taller name, with no empty line where both take one.
                figures.forEach { assertEquals("in $room dp, $line", names.maxOf(Rect::bottom), it.top, 0.5f) }
                names.map { it.height }.distinct().size
            }
        }
        assertEquals("a name of one line beside one of two, and two alike", setOf(1, 2), lines.toSet())
    }

    /** The names of a line change when its data comes in: "Média" and then "Média sem hoje". */
    @Test
    fun `figures side by side stay on one line when a name changes`() {
        var name by mutableStateOf("Média")
        val grids = listOf<@Composable (List<Pair<String, String>>) -> Unit>(
            { StatGrid(it, 2, Omb.colors.textSecondary, Omb.colors.text, rowGap = 12.dp) },
            { (one, two) -> AdaptiveCards({ m -> StatCard(R.drawable.ic_flag, one.first, one.second, m) }, { m -> StatCard(R.drawable.ic_flag, two.first, two.second, m) }) },
        )
        grids.forEachIndexed { i, grid ->
            name = "Média"
            show { grid(listOf(name to "8.120", "Meta" to "4 de 5 dias")) }
            within(352.dp)
            val ends = listOf("Média", "Média sem contar o dia de hoje, que ainda não acabou", "Média").map {
                name = it
                settle(100)
                val figures = listOf("8.120", "4 de 5 dias").map { figure -> at(figure)!!.top }
                assertEquals("grid $i, $it: $figures", 1, figures.distinct().size)
                figures.first() - at(it)!!.bottom
            }
            assertEquals("grid $i, from the taller name to the figures", 1, ends.distinct().size)
        }
    }

    /** The routine for the night was written in Material's letters, larger than the app's and half a point apart, and the chosen hour of the wheels in the phone's. */
    @Test
    fun `a text that names no style is written like the rest of the app, and Material's own parts in its letters`() {
        var styles = emptyMap<String, TextStyle>()
        show {
            val typography = MaterialTheme.typography
            styles = typography.javaClass.methods.filter { it.returnType == TextStyle::class.java && it.parameterCount == 0 }.associate { it.name.removePrefix("get") to it.invoke(typography) as TextStyle }
            Column {
                Text("sem estilo")
                Text("com o do app", style = Omb.text.body)
            }
        }
        assertEquals("${styles.keys}", 30, styles.size)
        assertEquals("other letters", emptySet<String>(), styles.filterValues { it.fontFamily !in setOf(Nunito, Bricolage) }.keys)
        assertEquals("room between the letters", emptyMap<String, Any>(), styles.mapValues { it.value.letterSpacing }.filterValues { it.isSp && it.value != 0f })
        assertEquals("a line that isn't a share of the letters", emptySet<String>(), styles.filterValues { !it.lineHeight.isEm }.keys)
        // Material centres each line of what it styles in its height, which changes no letter.
        fun style(text: String) = laid(text).layoutInput.style.copy(platformStyle = null, lineHeightStyle = null)
        assertEquals(style("com o do app"), style("sem estilo"))
    }

    @Test
    fun `labels under a chart never touch, and both ends always show`() {
        val hours = listOf("12 AM", "6", "12 PM", "6 ", "12  AM")
        show { LabelsAlong(hours, Omb.text.meta, Omb.colors.text) }
        val shown = (300 downTo 40 step 5).map { room ->
            within(room.dp)
            val there = hours.mapNotNull(::at)
            assertTrue("in $room dp", at(hours.first()) != null && at(hours.last()) != null)
            assertTrue("in $room dp: $there", there.zipWithNext().all { (a, b) -> a.right + 5 <= b.left || a.bottom <= b.top })
            assertEquals("in $room dp, the last one ends with the chart", room.toFloat(), there.last().right, 1f)
            there.size
        }
        // All, then one in two, and then the ends.
        assertEquals(listOf(5, 3, 2), shown.distinct())
    }

    /** A card beside another is as tall as its words ask for: labels that asked for two lines and took one left the other empty at its end. */
    @Test
    fun `labels under a chart ask a card for the lines that they take`() {
        show {
            Column(Modifier.height(IntrinsicSize.Min)) {
                LabelsAlong(listOf("00:00", "24:00"), Omb.text.meta, Omb.colors.text)
                Spacer(Modifier.weight(1f))
                Text("depois")
            }
        }
        for (room in listOf(200.dp, 50.dp)) {
            within(room)
            assertEquals("in $room", at("24:00")!!.bottom, at("depois")!!.top, 1f)
        }
    }

    @Test
    fun `what is beside a text goes under it before a word is split, and a figure that leads goes above`() {
        show {
            Column {
                TextWithSide(side = { Text("7h 20m") }) { Text("Monitoramento do sono") }
                TextWithSide(leads = true, side = { Text("812") }) { Text("de 10.000 passos") }
            }
        }
        within(300.dp)
        assertTrue(at("7h 20m")!!.left > at("Monitoramento do sono")!!.right && at("812")!!.right < at("de 10.000 passos")!!.left)
        within(130.dp)
        assertEquals(emptyList<String>(), badTexts())
        assertTrue(at("7h 20m")!!.top >= at("Monitoramento do sono")!!.bottom)
        within(70.dp)
        assertTrue(at("812")!!.bottom <= at("de 10.000 passos")!!.top)
    }

    @Test
    fun `notes beside a figure go under it before it is split, as many to a line as there is room for`() {
        val figure = "12.480"
        val notes = listOf("8,4\u00A0km", "11 de 12\u00A0h de pé")
        show { FigureWithNotes(figure = { Text(figure, style = Omb.text.figureL) }) { notes.forEach { Text(it) } } }
        val ways = (400 downTo 110 step 10).map { room ->
            within(room.dp)
            assertEquals("in $room dp", emptyList<String>(), badTexts())
            val (short, long) = notes.map { at(it.replace('\u00A0', ' '))!! }
            val beside = short.top < at(figure)!!.bottom
            for (note in listOf(short, long)) assertTrue("in $room dp", if (beside) note.right == room.toFloat() else note.top >= at(figure)!!.bottom)
            beside to (short.top == long.top)
        }
        // At its right one above the other, then under it in one line, and then in two.
        assertEquals(listOf(true to false, false to true, false to false), ways.distinct())
        dropScreen()
        show { Column { FigureWithNotes(figure = { Text(figure, style = Omb.text.figureL) }) {}; Text("Passos") } }
        within(at(figure)!!.width.dp + 1.dp)
        assertEquals("room for notes that aren't there", at(figure)!!.bottom, at("Passos")!!.top, 1f)
    }

    @Test
    fun `with large text the figure of a row stands at the end of its first line, or at the start of the next`() {
        show(fontScale = 1.5f) { FigureRow("Corrida", "há 2\u00A0dias", "12,4\u00A0km") }
        val ways = (400 downTo 120 step 10).map { room ->
            within(room.dp)
            assertEquals("in $room dp", emptyList<String>(), badTexts())
            val (title, figure) = at("Corrida")!! to at("12,4 km")!!
            val beside = figure.top < title.bottom
            if (beside) assertEquals("in $room dp", room - 16f, figure.right, 0.5f) else assertEquals("in $room dp", title.left, figure.left, 0.5f)
            assertTrue("in $room dp", at("há 2 dias")!!.top >= maxOf(title.bottom, figure.bottom) - 1)
            beside
        }
        assertEquals(listOf(true, false), ways.distinct())
    }

    /** With large letters "Condicionamento" and its figure have room only one under the other, and the arrow of the row went under both, though it had room beside them. */
    @Test
    fun `what stands at the end of a row goes under its words only when the widest of them has no room beside it`() {
        show(fontScale = 1.5f) {
            Column {
                ListRow("Condicionamento", "Bom", mark = { Text("46\u00A0ml") }, markAtEnd = true, trailing = { Text("Ver") })
                ListRow("Monitoramento", "À noite", mark = { Text("Em\u00A0teste") }, trailing = { Text("Abrir") })
            }
        }
        within(600.dp)
        val rows = listOf(listOf("Condicionamento", "46 ml", "Ver"), listOf("Monitoramento", "Em teste", "Abrir"))
        // The figure keeps 12 dp from the title that it shares a line with.
        val needed = rows.mapIndexed { i, (title, mark, end) -> maxOf(at(title)!!.width + if (i == 0) 12 else 0, at(mark)!!.width) + 12 + at(end)!!.width + 32 }
        val ways = (400 downTo 180 step 5).map { room ->
            within(room.dp)
            assertEquals("in $room dp", emptyList<String>(), badTexts())
            rows.mapIndexed { i, (title, mark, end) ->
                val (over, under, last) = Triple(at(title)!!, at(mark)!!, at(end)!!)
                val beside = last.left >= maxOf(over.right, under.right) && last.top < under.bottom
                if (abs(room - needed[i]) > 1) assertEquals("$title in $room dp, which needs ${needed[i]}", room > needed[i], beside)
                beside to (under.top >= over.bottom)
            }
        }
        // All in one line, then the mark under the title and what ends the row still beside both, and then all of them one under the other.
        for (i in rows.indices) assertEquals(rows[i][0], listOf(true to false, true to true, false to true), ways.map { it[i] }.distinct())
    }

    @Test
    fun `lines of a row that say different things stand apart, also where one of them takes two`() {
        val (newer, older) = "24 de dez., 22:41 · Conectado" to "24 de dez., 22:10 · Desconectado"
        show { ListRow("Conexões recentes", "$newer\n$older") }
        val taken = listOf(400, 200).map { room ->
            within(room.dp)
            assertEquals("in $room dp", 4f, at(older)!!.top - at(newer)!!.bottom, 0.5f)
            lines(newer).size
        }
        assertEquals(listOf(1, 2), taken)
    }

    @Test
    fun `an action goes under the start of its text before a word is split, and with large text before a line is`() {
        val text = "Sem a pulseira"
        val piece: @Composable () -> Unit = { TextWithAction(action = { Text("Conectar") }) { Text(text) } }
        fun beside() = at("Conectar")!!.left > at(text)!!.right
        fun under() = at("Conectar")!!.top >= at(text)!!.bottom && at("Conectar")!!.left == 0f
        show(piece = piece)
        within(170.dp)
        assertTrue(beside() && lines(text).size > 1)
        within(120.dp)
        assertTrue(under())
        assertEquals(emptyList<String>(), badTexts())
        dropScreen()
        show(fontScale = 1.5f, piece)
        within(300.dp)
        assertTrue(beside())
        within(210.dp)
        assertTrue(under())
    }

    @Test
    fun `a text with nothing beside it has the whole line`() {
        show {
            Column {
                TextWithAction(action = {}) { Text("Sem a pulseira") }
                // Something that may hold buttons, and now has none.
                TextWithSide(side = { Row {} }) { Text("Conexão perdida") }
            }
        }
        for (text in listOf("Sem a pulseira", "Conexão perdida")) {
            within(300.dp)
            within(at(text)!!.width.dp + 1.dp)
            assertEquals(listOf(text), lines(text))
        }
    }

    @Test
    fun `each piece also says how much room it needs before it is laid out`() {
        // As in cards of the same height side by side, and in a row that moves sideways, where the width has no end.
        val asked: @Composable (@Composable () -> Unit) -> Unit = { piece ->
            Row(Modifier.horizontalScroll(rememberScrollState()).height(IntrinsicSize.Min)) { Box(Modifier.width(IntrinsicSize.Max)) { piece() } }
        }
        show {
            Column {
                asked { TextWithSide(side = { Text("7h 20m") }) { WholeText("Monitoramento do sono", Omb.text.rowTitle, Omb.colors.text) } }
                asked { EvenColumns(most = 2, gap = 8.dp) { listOf("Respirar", "Repouso agora").forEach { Text(it) } } }
                asked { LabelsAlong(listOf("00:00", "12:00", "24:00"), Omb.text.meta, Omb.colors.text) }
                asked { FigureWithNotes(figure = { Text("12.480", style = Omb.text.figureL) }) { Text("8,4\u00A0km") } }
            }
        }
        assertEquals(emptyList<String>(), badTexts())
        assertTrue(at("7h 20m")!!.left > at("Monitoramento do sono")!!.right)
        assertTrue(at("Repouso agora")!!.left > at("Respirar")!!.right && at("Respirar")!!.top >= at("7h 20m")!!.bottom)
        assertTrue(at("12:00") != null && at("00:00")!!.top >= at("Respirar")!!.bottom)
        assertTrue(at("8,4 km")!!.left > at("12.480")!!.right && at("12.480")!!.top >= at("00:00")!!.bottom)
    }

    /** Half as round as it is high, a button with three lines would cut the first letters of the longest ones. */
    @Test
    fun `the round corners of a button stay clear of its words however many lines they take`() {
        val buttons = mapOf<String, @Composable (String) -> Unit>(
            "text" to { TextButton({}) { Text(it) } },
            "pill" to { PillButton(it, {}) },
            "large pill" to { PillButton(it, {}, large = true) },
            "large pill with an icon" to { PillButton(it, {}, large = true, icon = R.drawable.ic_add) },
            "outlined pill" to { PillButton(it, {}, style = PillStyle.OUTLINED) },
            "choice" to { WideSegmented(listOf(1 to it, 2 to "Sempre"), selected = 1) {} },
        )
        // As narrow as its longest words let it be, a button has them from one end to the other: here tall letters at the ends of its first line, tails at those of its last.
        val labels = listOf("bananaq") + (0..3).map { "bananad" + " banana".repeat(it) + " pananaq" }
        for (fontScale in listOf(1f, 1.15f, 1.5f, 2f)) {
            if (fontScale > 1f) dropScreen()
            var shown by mutableStateOf("" to "")
            show(fontScale) { Box(Modifier.width(IntrinsicSize.Min)) { buttons[shown.first]?.invoke(shown.second) } }
            val cut = buttons.keys.associateWith { name ->
                labels.mapIndexedNotNull { i, label ->
                    shown = name to label
                    settle(100)
                    assertEquals(i + 1, lines(label).size)
                    if (unreadTexts().isEmpty()) null else i + 1
                }
            }
            assertEquals("cut in so many lines, at $fontScale", buttons.keys.associateWith { emptyList<Int>() }, cut)
        }
    }

    @Test
    fun `screens take their buttons from the app's parts and not from Material`() {
        val material = Regex("""import androidx\.compose\.material3\.(Text|Outlined|Elevated|FilledTonal)?Button\b""")
        val takers = File("src/main/kotlin").walk().filter { it.extension == "kt" && material in it.readText() }
        assertEquals(listOf("Buttons.kt"), takers.map { it.name }.toList())
    }

    /** Models write in Markdown even when nobody asks for it. */
    @Test
    fun `an answer of the assistant is told by its headings and lists, not by the marks for them`() {
        val answer = """
            ## Resumo da noite
            Você dormiu **6h 42m**, 28 min a menos do que o seu usual.

            ### O que ajuda
            1. **Deitar às 23h** todos os dias, também no fim de semana e nas férias
               - sem telas na hora antes de dormir, nem para ler as notícias

            | Medida | Noite | Usual |
            |---|---:|---:|
            | Sono profundo | 52 min | 1h 10m |
        """.trimIndent()
        show(fontScale = 1.5f) { AnswerText(answer) }
        listOf(328.dp, 240.dp).forEach { room ->
            within(room)
            assertEquals("in $room", emptyList<String>(), badTexts() + unreadTexts())
            val said = texts()
            assertEquals(
                listOf(
                    "Resumo da noite", "Você dormiu 6h 42m, 28 min a menos do que o seu usual.",
                    "O que ajuda",
                    "1.  Deitar às 23h todos os dias, também no fim de semana e nas férias",
                    "•  sem telas na hora antes de dormir, nem para ler as notícias",
                    "•  Sono profundo · Noite: 52 min · Usual: 1h 10m",
                ),
                said,
            )
            fun whole(start: String) = said.first { it.startsWith(start) }
            // A heading is nearer to what it speaks of than to what comes before it.
            val (before, heading, after) = listOf("Você dormiu", "O que ajuda", "1.  Deitar").map { at(whole(it))!! }
            assertTrue("in $room", heading.top - before.bottom > after.top - heading.bottom)
            // An item has its other lines under its first word, and one inside another goes further in.
            val starts = listOf("1.  Deitar", "•  sem telas").map(::whole).map(::lineStarts)
            starts.forEach { (mark, word, next) ->
                assertEquals("in $room", word, next, 1f)
                assertTrue("in $room", mark < word)
            }
            assertTrue("in $room", starts[1].first() > starts[0].first())
        }
    }

    /** The two ran on one under the other as one text, with nothing but a name in bold to tell where the second began. */
    @Test
    fun `two answers stand each on a card of its own under the name of who gave it`() {
        val said = listOf("Você dormiu menos do que costuma. Deite-se às 22:30.", "Você dormiu menos do que costuma. Evite telas na cama.")
        val (first, second) = listOf(SleepAssistantProvider.CLAUDE to said[0], SleepAssistantProvider.GEMINI to said[1]).map { (who, text) -> ProviderOutcome(who, who.defaultModel, text, null) }
        for (fontScale in listOf(1f, 2f)) {
            if (fontScale > 1f) dropScreen()
            show(fontScale) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { ComparisonResults(ComparisonOutcome(first, second, "A1B2"), "A1B2") } }
            assertEquals("at $fontScale", emptyList<String>(), badTexts() + unreadTexts())
            val order = written().filter { "Claude (" in it || "Gemini (" in it || it in said || it == "Comparação feita neste celular" }
            assertEquals("at $fontScale", listOf("Claude (${first.model})", said[0], "Gemini (${second.model})", said[1], "Comparação feita neste celular"), order)
            // From the end of what is said on one card to the title of the next: the margins of both and the gap between them.
            order.map { at(it)!! }.zipWithNext { over, under -> under.top - over.bottom }.forEachIndexed { i, gap -> assertTrue("at $fontScale, $gap dp under '${order[i]}'", if (i % 2 == 0) gap < 20 else gap > 40) }
        }
    }

    /** Where an answer came from was there to be copied, and nothing else. */
    @Test
    fun `an address in an answer opens the page`() {
        show(fontScale = 1.5f) { AnswerText("Dormir **7 h** ou mais [1].\n\n- Veja https://a.example/sono/quantas-horas-um-adulto-precisa-dormir.") }
        within(240.dp)
        val said = texts().last()
        assertTrue("$said is in one line", lines(said).size > 1)
        val page = nodes().single { it.config.getOrNull(SemanticsActions.OnClick) != null }
        finger(page, 0f)
        settle(300)
        val asked = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, asked?.action)
        assertEquals("https://a.example/sono/quantas-horas-um-adulto-precisa-dormir", asked?.dataString)
    }

    /** From the left of the window, in dp: where [text] starts, where its first word does after "1." or "•", and where its second line does. */
    private fun lineStarts(text: String): List<Float> {
        val laid = laid(text)
        return listOf(0, text.indexOf("  ") + 2, laid.getLineStart(1)).map { at(text)!!.left + laid.getHorizontalPosition(it, usePrimaryDirection = true) / 2 }
    }

    /** The check that the other tests lean on. A range may go on after its dash, and the name of an app anywhere. */
    @Test
    fun `a number split in two or from its unit counts as torn`() {
        val held = listOf("6h\u00A042m", "13.812", "1.614\u00A0kcal", "46\u00A0ml/\uFEFFkg/\uFEFFmin", "12:34:56", "24/12/2026")
        val free = listOf("12.000–13.812", "com.example.app")
        var text by mutableStateOf("")
        show { Text(text, style = Omb.text.figureL) }
        (held + free).forEach {
            text = it
            within(300.dp)
            assertEquals(emptyList<String>(), badTexts())
            val said = it.replace('\u00A0', ' ').replace("\uFEFF", "")
            within((at(said)!!.width * 0.8f).dp)
            assertTrue("$it has one line", lines(said).size > 1)
            assertEquals(if (it in held) listOf("tears a word of '$said'") else emptyList(), badTexts())
        }
    }

    /** The words of a row that got its check went on to one more line, and all the rows under it moved. */
    @Test
    fun `picking one of a list moves none of its words`() {
        val names = listOf("Bicicleta em ambiente fechado", "Treino intervalado de alta intensidade", "Outro treino em ambiente fechado")
        var on by mutableStateOf(-1)
        show(1.5f) { RowGroup { names.forEachIndexed { i, name -> row { ChoiceRow(name, on == i, "A pulseira mede a frequência cardíaca") { on = i } } } } }
        within(320.dp)
        fun places() = parts().filter { SemanticsActions.GetTextLayoutResult in it.config }.map { words(it) to it.boundsInRoot }
        val before = places()
        assertEquals("${texts()}", 6, before.size)
        for (i in names.indices) {
            tap(names[i])
            assertEquals(i, on)
            assertEquals(before, places())
        }
    }

    /** So is what a hand or a code leaves in a text by mistake. */
    @Test
    fun `a slip of the pen counts as a fault`() {
        val slips = listOf(
            "Dormiu  bem", "Dormiu bem..", "Dormiu bem , e acordou", "Dormiu bem .", "Média de %1\$s", "Meta de null passos", "1\u00A0noites", "0 de 1\u00A0metas", "1\u00A0days",
        )
        val right = listOf(
            "Buscando…", "Buscando...", "1.\u00A0\u00A0Uma resposta", "•\u00A0\u00A0Uma resposta", "Um arquivo\u00A0.fit", "1\u00A0noite", "21\u00A0noites", "2,1\u00A0horas",
            "1\u00A0mês", "100%",
        )
        var text by mutableStateOf("")
        show { Text(text, style = Omb.text.body) }
        (slips + right).forEach {
            text = it
            within(300.dp)
            assertEquals(if (it in slips) listOf("has a slip in '${it.replace('\u00A0', ' ')}'") else emptyList(), badTexts())
        }
    }

    /** Else the title of a page touches the status bar above it and the first card below. */
    @Test
    fun `a title of any number of lines has air over and under it`() {
        val title = "Descobertas do sono"
        val from = "Desde 12 de dezembro"
        for (fontScale in listOf(1f, 2f)) {
            if (fontScale > 1f) dropScreen()
            show(fontScale) { Column { OmbTopBar(title, onBack = {}, subtitle = from); Text("Primeiro cartão") } }
            for (room in listOf(384.dp, 240.dp)) {
                within(room)
                val first = at(title)!!
                assertTrue("at $fontScale in $room: $first", first.top >= 8f)
                assertTrue("at $fontScale in $room", at("Primeiro cartão")!!.top - at(from)!!.bottom >= 8f)
            }
        }
    }

    @Test
    fun `a height asked of a text counts the lines that it has beside the rest`() {
        show {
            Column {
                Box(Modifier.height(IntrinsicSize.Min)) { TextWithSide(side = { Text("7h 20m") }) { Text("Monitoramento do sono") } }
                Text("De manhã")
            }
        }
        val lines = listOf(300.dp, 220.dp, 120.dp).map { room ->
            within(room)
            assertEquals("in $room", emptyList<String>(), badTexts())
            assertTrue("in $room", at("De manhã")!!.top >= maxOf(at("7h 20m")!!.bottom, at("Monitoramento do sono")!!.bottom))
            lines("Monitoramento do sono").size to (at("7h 20m")!!.top >= at("Monitoramento do sono")!!.bottom)
        }
        // On one line, on two beside the figure, and on two over it.
        assertEquals(listOf(1 to false, 2 to false, 2 to true), lines)
    }

    /** Each took 48 dp of its card for one line of text: a hole over and under it. Android lets a finger reach that far around what is smaller. */
    @Test
    fun `a text button takes the room of its words, and a finger that lands a little over or under them presses it`() {
        val pressed = mutableListOf<String>()
        val buttons = listOf("Editar as metas", "Ver mais", "Como é calculado")
        for (fontScale in listOf(1f, 2f)) {
            if (fontScale > 1f) dropScreen()
            show(fontScale) {
                Column(Modifier.padding(40.dp)) {
                    Text("Primeiro texto")
                    TextButton({ pressed += buttons[0] }, Modifier.inLine()) { Text(buttons[0]) }
                    Text("Segundo texto")
                    PillButton(buttons[1], { pressed += buttons[1] }, Modifier.inLine(), style = PillStyle.TEXT)
                    Text("Terceiro texto")
                    Explain("De onde vem.")
                    Text("Quarto texto")
                }
            }
            val lines = listOf("Primeiro texto", buttons[0], "Segundo texto", buttons[1], "Terceiro texto", buttons[2], "Quarto texto").map { it to at(it)!! }
            lines.zipWithNext { (over, first), (under, second) ->
                assertEquals("at $fontScale, '$over' and '$under' begin on one line", first.left, second.left, 0.5f)
                assertTrue("at $fontScale, ${second.top - first.bottom} dp between '$over' and '$under'", second.top - first.bottom in 0f..5f)
            }
            for (name in buttons) for (away in listOf(-20f, 20f)) {
                val button = generateSequence(parts().single { words(it) == name }) { it.parent }.first { SemanticsActions.OnClick in it.config }
                pressed.clear()
                finger(button, 0f, button.boundsInRoot.center + Offset(0f, away * 2))
                if (name == buttons[2]) assertEquals("at $fontScale, $away dp from the words", away < 0, sees("De onde vem.")) else assertEquals("at $fontScale, $away dp from the words", listOf(name), pressed)
            }
        }
    }
}
