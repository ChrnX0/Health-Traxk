package club.touchtech.openmemeband.ui

import android.content.Context
import android.graphics.Color
import android.hardware.biometrics.BiometricManager
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.graphics.Insets
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.halves
import club.touchtech.openmemeband.data.inGallery
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.io.File
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowSystemClock

/**
 * Nothing that is read or pressed stays under what the phone puts over the app: the keyboard and, lying down, its camera and the three
 * buttons at the sides. Android draws the app under them all, and only tells how far each goes. The sizes are those of a Galaxy S25+, in dp.
 */
class CoveredByThePhoneTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val standing = Insets.of(0, 36, 0, 24)
    private val dp get() = activity.resources.displayMetrics.density.toInt()

    private var high = LONG

    /** With the band near, for the replies it keeps, and two questions already asked every day. */
    private fun stand(fontScale: Float = 1f, width: Int = SHORT, height: Int = LONG) {
        high = height
        WristQuestionStore.save(app, WristQuestions.Question("coffee", "Tomou café depois das 14:00?", 21 * 60))
        WristQuestionStore.save(app, WristQuestions.Question("walk", "Caminhou hoje?", 22 * 60))
        open(width = width, height = height, fontScale = fontScale)
        band.connect()
        settle(1500)
        cover(standing)
    }

    @After
    fun farAway() {
        band.disconnect()
        File(app.filesDir, "photo-face").deleteRecursively()
    }

    private fun write(on: Boolean) = cover(standing, keyboard = if (on) KEYBOARD else 0)

    private fun fields() = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }

    private fun moves() = nodes().filter { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.config.getOrNull(SemanticsActions.ScrollBy) != null }

    /** The part of the page that moves under a finger, as far as it is on screen. */
    private fun page() = moves().maxBy { it.boundsInWindow.width * it.boundsInWindow.height }

    private fun move(by: Float) {
        page().config[SemanticsActions.ScrollBy].action?.invoke(0f, by)
        settle(300)
    }

    private fun bottom(node: SemanticsNode) = (node.positionInWindow.y.toInt() + node.size.height) / dp

    /** What the keyboard covers of the fields of [route] while they are written in, each from where it first comes into view. */
    private fun coveredFields(route: Route): List<String> {
        go(route)
        // Those further down a list come into being as it moves.
        await { fields().isNotEmpty() || moves().any { it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0 } }
        val written = mutableSetOf<String>()
        val covered = mutableListOf<String>()
        while (true) {
            for (field in fields()) {
                if (!whole(field) || bottom(field) > high - standing.bottom || !written.add("${field.id} ${words(field)}")) continue
                field.config[SemanticsActions.RequestFocus].action?.invoke()
                write(true)
                val ends = bottom(fields().first { it.id == field.id })
                if (ends > high - KEYBOARD) covered += "$route: '${words(field)}' ends at $ends"
                write(false)
            }
            val at = page().config[SemanticsProperties.VerticalScrollAxisRange]
            if (at.value() >= at.maxValue()) break
            move(STEP * dp)
        }
        assertTrue("nothing to write in on $route", written.isNotEmpty())
        back()
        return covered
    }

    @Test
    fun `what is being written is seen above the keyboard`() {
        stand()
        assertEquals("", coveredFields(Route.WristQuestions).joinToString("\n"))
    }

    private val withFields = listOf(
        Route.WristQuestions, Route.QuickReplies, Route.AppRules("com.example.chat"), Route.SettingsSub(SettingsPage.MOVE_PHONE),
        Route.VibrationEditor(), Route.Setup, Route.AppPicker,
    )

    @Test
    fun `what is being written is seen above the keyboard with the largest text`() {
        stand(fontScale = 2f)
        assertEquals("", withFields.flatMap(::coveredFields).joinToString("\n"))
    }

    /** The keyboard leaves less than half of such a screen, so a tall title goes up with its page from then on. */
    @Test
    fun `what is being written is seen above the keyboard with the screen zoom and the text at their largest`() {
        stand(fontScale = 2f, width = 320, height = 693)
        assertEquals("", withFields.flatMap(::coveredFields).joinToString("\n"))
    }

    /** Such a window rises with the keyboard, and only then moves what is in it. With Android's animations off, as here, it does so just once. */
    @Test
    fun `what is written in a window at the bottom is seen above the keyboard`() {
        WellbeingStore.save(app, Wellbeing.Symptom("a", "Palpitação", System.currentTimeMillis() / 1000 - 86_400, 5, 12))
        stand()
        go(Route.Symptoms)
        tap("Palpitação")
        write(false)
        fun note() = fields().first { it.config.getOrNull(SemanticsProperties.HintText) == "Anotação" }
        note().config[SemanticsActions.RequestFocus].action?.invoke()
        write(true)
        assertTrue("it ends at ${bottom(note())}", bottom(note()) <= LONG - KEYBOARD)
    }

    /** Two fields, one under the other, and the keyboard is up before the second one is touched. */
    @Test
    fun `an account is typed in above the keyboard, with the largest text too`() {
        for (fontScale in listOf(1f, 2f)) {
            stand(fontScale)
            go(Route.Cpap)
            while (nodes().none { words(it) == "Entrar na conta do myAir" && whole(it) }) move(STEP * dp)
            tap("Entrar na conta do myAir")
            assertSees("Entrar no myAir")
            write(true)
            for (label in listOf("E-mail", "Senha")) {
                fun field() = inFront().first { label in words(it) && it.config.getOrNull(SemanticsActions.SetText) != null }
                field().config[SemanticsActions.RequestFocus].action?.invoke()
                settle(600)
                assertTrue("$label ends at ${bottom(field())} at $fontScale", whole(field()) && bottom(field()) <= LONG - KEYBOARD)
            }
            dropScreen()
        }
    }

    /** The bar of the tabs stays where it is, under the keyboard: over it, it would take room from the page. */
    @Test
    fun `all of a page can be read while something is written in it`() {
        stand()
        go(Tab.BAND)
        fun ends() = (page().boundsInWindow.bottom / dp).toInt()
        fun bar() = nodes().first { words(it) == "Treinos" }.positionInWindow.y
        val (page, bar) = ends() to bar()
        write(true)
        assertEquals("a tab", LONG - KEYBOARD, ends())
        assertEquals("the bar of the tabs", bar, bar())
        write(false)
        assertEquals("a tab with the keyboard gone", page, ends())
        go(Route.QuickReplies)
        write(true)
        assertEquals("a page over it", LONG - KEYBOARD, ends())
    }

    @Test
    fun `a message at the bottom is read above the keyboard`() {
        stand()
        go(Route.QuickReplies)
        write(true)
        ViewModelProvider(activity)[HealthViewModel::class.java].tell("Resposta guardada")
        assertSees("Resposta guardada")
        settle(600)
        assertTrue("${bottom(nodes().first { words(it) == "Resposta guardada" })}", bottom(nodes().first { words(it) == "Resposta guardada" }) <= LONG - KEYBOARD)
    }

    /** Where something is drawn in the outer [left] and [right] of the screen: a line across there that isn't all of one colour, as the ground is. */
    private fun asides(where: Any, left: Int, right: Int): List<String> {
        val screen = screen()
        val line = IntArray(screen.width)
        fun rows(from: Int, wide: Int) = (0 until screen.height).filter { y ->
            screen.getPixels(line, 0, screen.width, 0, y, screen.width, 1)
            (from until from + wide).any { line[it] != line[from] }
        }
        val found = listOf("left" to rows(0, left * dp), "right" to rows(screen.width - right * dp, right * dp))
        screen.recycle()
        return found.filter { it.second.isNotEmpty() }.map { (side, rows) -> "$where: at the $side from ${rows.first() / dp} to ${rows.last() / dp}" }
    }

    /** Every tab, and pages that put together their own ground, their own top or a button over the list. */
    private fun lying(bars: Insets, camera: Insets) {
        open(width = LONG, height = SHORT)
        cover(bars, camera)
        val left = maxOf(bars.left, camera.left)
        val right = maxOf(bars.right, camera.right)
        val pages = listOf(
            Route.Sleep(), Route.MetricDetail(Metric.HEART_RATE), Route.ActiveMinutes(), Route.LightMovement(), Route.Alarms, Route.QrCodes, Route.Tasks, Route.AppPicker,
            Route.VibrationEditor(), Route.Explorer, Route.RibbonField, Route.Breathing, Route.Setup, Route.SettingsSub(SettingsPage.PROFILE), Route.PhotoFace,
        )
        // Its button is only there with a photo.
        runBlocking { app.features.photoFaces.add(listOf(inGallery(halves(Color.RED)))) }
        val found = Tab.entries.flatMap { tab ->
            go(tab)
            asides(tab, left, right)
        } + pages.flatMap { page ->
            go(page)
            asides(page, left, right).also { back() }
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `lying down, nothing is under the camera or under the buttons`() = lying(Insets.of(0, 24, 48, 0), Insets.of(36, 0, 0, 0))

    @Test
    fun `lying down the other way, nothing is under the camera or under the buttons`() = lying(Insets.of(48, 24, 0, 0), Insets.of(0, 0, 36, 0))

    /** What can be pressed reaches up to 6 dp further, on each side, than what is drawn of it. */
    private fun whole(node: SemanticsNode, unseen: Int = 0) = node.size.height > 0 && node.boundsInWindow.height >= node.size.height - unseen * dp

    /** From where to where a part goes across the window, in dp, with what is out of it. */
    private fun across(node: SemanticsNode) = (node.layoutInfo.getModifierInfo().firstOrNull()?.coordinates ?: node.layoutInfo.coordinates).let {
        it.localToWindow(Offset.Zero).x / dp..it.localToWindow(Offset(it.size.width.toFloat(), 0f)).x / dp
    }

    /** Moves to the end whatever the window at the front has that moves. */
    private fun toTheEnd() = repeat(4) {
        moves().forEach { it.config[SemanticsActions.ScrollBy].action?.invoke(0f, 10_000f) }
        settle(300)
    }

    private fun wholeAtTheEnd(says: String) {
        assertSees(says)
        toTheEnd()
        val found = nodes().firstOrNull { says in words(it) }
        assertTrue("$says is at ${found?.boundsInWindow}, ${found?.size}", found != null && whole(found, unseen = 6))
    }

    /** The years are a list of their own, inside the window that moves. */
    @Test
    fun `lying down, any day of any year can be chosen`() {
        open(width = LONG, height = SHORT)
        var chosen: LocalDate? = null
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { PickDateDialog(LocalDate.of(2026, 12, 24), { chosen = it }, {}) } }
        wholeAtTheEnd("31 de dezembro de 2026")
        tap("Dezembro de 2026")
        assertSees("2031")
        toTheEnd()
        wholeAtTheEnd("2100")
        tap("2100")
        wholeAtTheEnd("31 de dezembro de 2100")
        tap("31 de dezembro de 2100")
        tap("OK")
        assertEquals(LocalDate.of(2100, 12, 31), chosen)
    }

    /** Android's calendar is 360 dp wide, and the screen has 320 with its largest zoom: the last day of each week and the buttons were partly out. */
    @Test
    fun `with the screen zoom at its largest, the calendar has both its sides`() {
        open(width = 320, height = 693)
        var chosen: LocalDate? = null
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { PickDateDialog(LocalDate.of(2026, 12, 24), { chosen = it }, {}) } }
        assertSees("31 de dezembro de 2026")
        val out = nodes().map { words(it) to across(it) }.filter { (_, sides) -> sides.start < 0 || sides.endInclusive > 320 }
        assertEquals("out of the screen", emptyList<Any>(), out)
        tap("26 de dezembro de 2026")
        tap("OK")
        assertEquals(LocalDate.of(2026, 12, 26), chosen)
    }

    /** Also with everything on screen as large as Android can make it. */
    @Test
    fun `lying down with the largest text, the locked app can be unlocked`() {
        open(width = 693, height = 320, fontScale = 2f)
        app.getSharedPreferences("sensitive_lock", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java)).setCanAuthenticate(true)
        try {
            SensitiveLock.onStop()
            ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
            SensitiveLock.onStart(app)
            assertSees("Dados de saúde bloqueados")
            cover(Insets.of(0, 24, 48, 0), Insets.of(36, 0, 0, 0))
            fun part(says: String) = nodes().first { says in words(it) }
            assertTrue("the title is at ${part("Dados de saúde bloqueados").boundsInWindow}", whole(part("Dados de saúde bloqueados")))
            toTheEnd()
            assertTrue("the button is at ${part("Desbloquear").boundsInWindow}", whole(part("Desbloquear")))
            assertTrue("the button covers what it opens", bottom(part("segundo plano")) <= part("Desbloquear").positionInWindow.y / dp)
        } finally {
            SensitiveLock.setEnabled(activity, false)
        }
    }

    private companion object {
        const val LONG = 832
        const val SHORT = 384

        /** With its row of tools and the line under it. */
        const val KEYBOARD = 320

        /** So little that a field is first seen near the end of the screen. */
        const val STEP = 64f
    }
}
