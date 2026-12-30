package club.touchtech.openmemeband.ui

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.LivedDays.Companion.UNNAMED
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.today.Period
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A window with little height: the app beside another one, or the phone lying down. With large letters the title and the buttons that stay in
 * place there would leave no more than a strip for the rest of the page. The sizes are those of a Galaxy S25+, in dp.
 */
class LowWindowsTest : WholeTexts() {
    private val dp get() = activity.resources.displayMetrics.density

    /** One of each way in which a page has its title in place, some with buttons under it. */
    private val pages = listOf(
        Tab.TRENDS, Route.HealthArea(HealthArea.RECOVERY), Route.Sleep(), Route.Sleep(period = Period.MONTH), Route.MetricDetail(Metric.SPO2), Route.ActiveMinutes(), Route.LightMovement(), Route.PhoneAlarm,
        Route.AppPicker, Route.AppRules("com.example.chat"),
    )

    /** Half of the screen, with its largest zoom and the largest letters. */
    private fun half() = open(width = 320, height = 342, fontScale = 2f)

    private fun show(page: Any) {
        if (page is Tab) go(page) else go(page as Route)
        await { page is Tab || sees("Voltar") || sees("Fechar") }
        // Until it has read everything it has little under its title, and nothing that moves.
        if (page is Route.HealthArea) waitForReaders()
    }

    private fun moves(node: SemanticsNode) = SemanticsProperties.VerticalScrollAxisRange in node.config && SemanticsActions.ScrollBy in node.config

    /** What can be moved on this screen, each as far as it is seen. */
    private fun moving() = inFront().filter { moves(it) && it.layoutInfo.isPlaced && it.boundsInWindow.width > 0 && it.boundsInWindow.height > 0 }

    /** The cards of the page: what moves and has nothing else in it that does. */
    private fun cards() = moving().filter { node -> all(node).none { it !== node && moves(it) } }.maxBy { it.boundsInWindow.width * it.boundsInWindow.height }

    private fun title() = nodes().first { SemanticsProperties.Heading in it.config && it.layoutInfo.isPlaced }

    private fun top() = title().positionInWindow.y / dp

    /**
     * The texts on the screen, each with where it is: by its bounds, for a card in the place of another one that had more space over it, as a list makes
     * them, may still have the position of that one, a gap further down than it is drawn.
     */
    private fun shown() = nodes().filter { words(it).isNotBlank() && it.layoutInfo.isPlaced && it.boundsInWindow.height > 0 }
        .map { "${words(it)} at ${it.boundsInWindow.top} to ${it.boundsInWindow.bottom}" }

    /** Far enough for any title to be gone. */
    private fun read() = repeat(2) { finger(cards(), -300f) }

    private fun backToTheStart() = repeat(6) { finger(cards(), 300f) }

    @Test
    fun `what stays in place leaves two thirds of every page`() {
        aDay()
        half()
        band.connect()
        settle(1200)
        val routes = listOf(Route.Sleep(), Route.Sleep(period = Period.WEEK), Route.Sleep(period = Period.MONTH)) + Metric.entries.map { Route.MetricDetail(it) } + listOf(
            Route.ActiveMinutes(), Route.LightMovement(), Route.Workout(at(18, 10)), Route.OtherAppMetric("weight"), Route.SportZones, Route.TrainingCalendar,
            Route.TrainingWeeks(), Route.TrainingMonths(), Route.Vo2Max, Route.HomeTests, Route.BalanceTest, Route.WalkTest, Route.BalanceTry, Route.WalkRun, Route.ChairTest, Route.ChairTry, Route.StandTest, Route.StandRun, Route.StrengthLog, Route.MuscleSets, Route.Symptoms, Route.Labs,
            Route.Discoveries, Route.RibbonField, Route.Explorer, Route.Breathing, Route.Tips(), Route.CpapNight(LocalDate.of(2025, 12, 28)),
        ) + HealthArea.entries.map(Route::HealthArea) + CONTROL_PAGES
        val height = 342 * dp
        val strips = (Tab.entries + routes).mapNotNull { page ->
            show(page)
            val moving = moving().maxOfOrNull { it.boundsInWindow.height }
            // The bar of the tabs is no part of the page.
            val end = if (page is Tab) moving().maxOfOrNull { it.boundsInWindow.bottom } ?: height else height
            if (page !is Tab) back()
            if (moving == null || moving * 3 >= end * 2) null else "$page: ${(moving / dp).toInt()} of ${(end / dp).toInt()} dp"
        }
        assertEquals("", strips.joinToString("\n"))
    }

    @Test
    fun `the title goes up with the page and is back at its start`() {
        aDay()
        half()
        val wrong = mutableListOf<String>()
        for (page in pages) {
            show(page)
            val start = shown()
            val before = top()
            finger(title(), -60f)
            if (top() > before - 40) wrong += "$page: a finger on the title moves it from $before to ${top()}"
            read()
            val seen = cards().boundsInWindow
            if (seen.height * 3 < seen.bottom * 2) wrong += "$page: ${(seen.height / dp).toInt()} of ${(seen.bottom / dp).toInt()} dp"
            backToTheStart()
            if (shown() != start) wrong += "$page: at its start again it has ${shown().take(8)} and had ${start.take(8)}"
            if (page !is Tab) back()
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `with more room the title stays in place`() {
        aDay()
        open(width = 384, height = 640)
        for (page in pages) {
            show(page)
            val before = top()
            finger(title(), -60f)
            finger(cards(), -300f)
            assertEquals("$page", before, top())
            if (page !is Tab) back()
        }
    }

    /** The keyboard leaves half of the screen, as another app beside this one does. */
    @Test
    fun `a title that went up is back in its place once there is room for it`() {
        open(width = 320, height = 693, fontScale = 2f)
        val bars = Insets.of(0, 36, 0, 24)
        cover(bars)
        go(Route.AppPicker)
        val before = top()
        cover(bars, keyboard = 320)
        assertEquals("with the keyboard", before, top())
        read()
        assertTrue("the title is still at ${top()}", top() < 0)
        cover(bars)
        assertEquals("without it", before, top())
        cover(bars, keyboard = 320)
        assertEquals("with it again", before, top())
    }

    @Test
    fun `another day begins with its title`() {
        aDay()
        lit()
        half()
        for (page in listOf(Route.MetricDetail(Metric.STEPS), Route.LightMovement())) {
            go(page)
            val before = top()
            read()
            assertTrue("$page: the title is still at ${top()}", top() < 0)
            val days = nodes().first { SemanticsProperties.HorizontalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }
            days.config[SemanticsActions.ScrollBy].action?.invoke(-320 * dp, 0f)
            settle(900)
            assertSees("Ontem")
            assertEquals("$page", before, top())
            back()
        }
    }

    @Test
    fun `a page seen again is where it was`() {
        aDay()
        half()
        go(Route.Sleep())
        read()
        val before = shown()
        assertFalse("$before", before.any { it.startsWith("Dia ") })
        go(Route.Alarms)
        back()
        await { shown() == before }
        assertEquals("after another page", before, shown())
        rotate()
        await { shown() == before }
        assertEquals("with the phone turned", before, shown())
    }

    /** The page is there again before anything of what it shows is read, with less of a top and no card under it. */
    @Test
    fun `a page is where it was once Android had ended the app`() {
        aDay()
        half()
        val wrong = pages.mapNotNull { page ->
            show(page)
            read()
            val before = shown()
            assertTrue("$page: the title is still at ${top()}", top() < 0)
            openAgainFrom(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName))
            // What it reads comes within a moment. Longer than that, it stays wherever it is.
            repeat(20) { if (shown() != before) settle(200) }
            val after = shown()
            if (page !is Tab) back()
            if (after == before) null else "$page: it was at ${before.take(4)} and is at ${after.take(4)}"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    private val longTitle = "Remover 6 tarefas repetidas da pulseira?"

    /** A question with a long title, in a window this [high] with the largest letters. */
    private fun ask(high: Int) {
        open(width = 320, height = high, fontScale = 2f)
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                OmbDialog(onDismiss = {}, title = { Text(longTitle) }, confirmButton = { Text("Remover") }) {
                    repeat(8) { Text("Tomar o remédio da pressão às ${it + 8}:30") }
                }
            }
        }
        assertSees(longTitle)
    }

    @Test
    fun `the title of a window that asks moves with the rest where there is little room`() {
        fun withTheRest() = all(cards()).any { longTitle in words(it) }
        ask(342)
        assertTrue("half of the screen", withTheRest())
        ask(693)
        assertFalse("the whole screen", withTheRest())
    }

    /** Material's own title is half as large again as a card's. */
    @Test
    fun `a title that says nothing of its letters has those of every other question`() {
        ask(342)
        assertEquals("half of the screen", 16.sp, laid(longTitle).layoutInput.style.fontSize)
        ask(693)
        assertEquals("the whole screen", 16.sp, laid(longTitle).layoutInput.style.fontSize)
    }

    /** Material's own keeps its title in place, whatever is left for the rest. */
    @Test
    fun `every window that asks is the app's own`() {
        val material = "import androidx.compose.material3.AlertDialog\n"
        val takers = File("src/main/kotlin").walk().filter { it.extension == "kt" && material in it.readText() }
        assertEquals(listOf("Dialogs.kt"), takers.map { it.name }.toList())
    }

    /** Down the page until what [says] so is in sight whole, and a touch on it. */
    private fun reach(says: String, most: Int = 12) {
        repeat(most) { if (inFront().none { says in words(it) && it.boundsInWindow.height == it.size.height.toFloat() }) finger(cards(), -80f) }
        tap(says)
    }

    @Test
    fun `the days of the morning try and the last connections are answered in half of the screen`() {
        ConnectionHistoryStore.record(app, connected = true)
        half()
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        reach("Dias para tentar sincronizar ao acordar")
        assertSees("Escolha os dias")
        reach("sábado")
        tap("Salvar")
        assertGone("Escolha os dias")
        assertSees("6 de 7 dias escolhidos")
        reach("Conexões recentes")
        assertSees("· Conectado")
        tap("Apagar histórico")
        assertSees("Apagar o histórico de conexão?")
        assertEquals(1, ConnectionHistoryStore.list(app).size)
        tap("Apagar histórico")
        assertSees("Nenhum evento de conexão")
        assertTrue(ConnectionHistoryStore.list(app).isEmpty())
    }

    @Test
    fun `what moves the heart gets a name, is left out and erased in half of the screen`() {
        LivedDays(app).run {
            pulse()
            moments()
        }
        half()
        go(Route.HeartMover(Kind.PLACE, "$UNNAMED"))
        reach("Dar um nome a este lugar")
        type("Nome do lugar", "Academia")
        tap("Salvar")
        assertGone("Nome do lugar")
        assertSees("Mudar o nome")
        reach("Deixar de fora", most = 120)
        assertSees("Deixar Academia de fora?")
        tap("Deixar de fora")
        go(Route.HeartMovers)
        reach("Apagar o que foi anotado", most = 200)
        assertSees("Apagar as mensagens, as chamadas de apps, as músicas, os apps e os lugares anotados até agora?")
        tap("Apagar")
        await { !MomentLog.get(app).noted().any }
        assertTrue(MomentLog.get(app).leftOut().isEmpty())
    }

    @Test
    fun `the first steps leave room and reach their button`() {
        half()
        band.connect()
        settle(1200)
        go(Route.Setup)
        assertSees("Passo 2 de 2")
        val seen = cards().boundsInWindow
        assertTrue("${(seen.height / dp).toInt()} of 342 dp", seen.height * 3 >= 342 * dp * 2)
        repeat(8) { finger(cards(), -300f) }
        val button = nodes().last { words(it) == "Conectar" || words(it) == "Salvar e conectar" }
        assertTrue("$button", button.boundsInWindow.height == button.size.height.toFloat() && button.boundsInWindow.bottom <= 342 * dp)
    }
}
