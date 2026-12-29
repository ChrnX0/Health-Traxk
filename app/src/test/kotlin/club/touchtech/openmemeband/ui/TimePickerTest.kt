package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The window that asks for a time is whole in view, with nothing to scroll, however the phone is held. Where the dial of its clock has no
 * room there are two wheels. The sizes are those of a Galaxy S25+, in dp.
 */
class TimePickerTest : WholeTexts() {
    private val dp get() = activity.resources.displayMetrics.density

    /** Standing, half of the screen, lying down; then each with the largest zoom of the screen, and the last one less Android's bars. */
    private val standing = listOf(384 to 832, 320 to 693)
    private val low = listOf(384 to 400, 832 to 384, 320 to 342, 609 to 296, 609 to 260)

    private var picked: Pair<Int, Int>? = null

    private fun ask(hour: Int, minute: Int, twelve: Boolean = false) {
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                key(hour, twelve) { OmbTimePickerDialog(hour, minute, { h, m -> picked = h to m }, {}, is24Hour = !twelve) }
            }
        }
        await { inFront().any { words(it) == "OK" } }
        settle(600)
    }

    private fun wheels() = inFront().filter { SemanticsActions.SetProgress in it.config }

    private fun wheel(name: String): SemanticsNode = wheels().first { words(it) == name }

    /** Its title is in view, and not only measured. */
    private fun titled() = inFront().any { words(it) == "Escolha um horário" && it.layoutInfo.isPlaced }

    private fun says(name: String) = wheel(name).config[SemanticsProperties.StateDescription].replace('\u00a0', ' ')

    /** What isn't whole in the window at the front. The numbers beside the one that a wheel is at may go under its edge. */
    private fun wrong(hour: Int, minute: Int): List<String> {
        val scroll = inFront().filter { n -> (n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f }.map { "has to be scrolled" }
        val cut = inFront().filter { (words(it).isNotBlank() || SemanticsActions.OnClick in it.config) && it.layoutInfo.isPlaced }
            .filter { it.boundsInWindow.height < it.size.height - 1 || it.boundsInWindow.width < it.size.width - 1 }.map { "hides part of '${words(it)}'" }
        val beside = Regex("hides part of '(\\d\\d?)'")
        val unread = unreadTexts().filter { said -> beside.matchEntire(said)?.let { it.groupValues[1].toInt() in listOf(hour, minute) } ?: true }
        return scroll + cut + badTexts() + unread
    }

    private fun wrongIn(windows: List<Pair<Int, Int>>, sizes: List<Float> = listOf(1f, 1.3f, 2f), also: () -> List<String> = { emptyList() }): String {
        val found = mutableListOf<String>()
        for ((width, height) in windows) for (letters in sizes) {
            open(width = width, height = height, fontScale = letters)
            for (twelve in listOf(false, true)) {
                ask(19, 35, twelve)
                (wrong(if (twelve) 7 else 19, 35) + also()).distinct().forEach { found += "$width x $height, letters $letters${if (twelve) ", AM/PM" else ""}: $it" }
            }
        }
        return found.joinToString("\n")
    }

    /** The app says "escolher" everywhere, and the clock asked to "selecionar". */
    @Test
    fun `the clock speaks the words of the app`() {
        open(width = 384, height = 832)
        ask(19, 35, twelve = true)
        val said = inFront().map { words(it) }
        assertEquals("$said", listOf("Escolha AM ou PM", "Escolha a hora", "Escolha os minutos"), said.flatMap { Regex("Escolha (?:AM ou PM|a hora|os minutos)").findAll(it) }.map { it.value }.distinct().sorted())
        assertEquals("of Material's own", emptyList<String>(), said.filter { "selec" in it.lowercase() })
    }

    /** As Android makes it, and not as the Android of the tests does by itself. */
    @Test
    fun `the window of a question is as narrow as on a phone`() {
        open(width = 832, height = 384)
        ask(7, 30)
        assertEquals(320, (screen().width / dp).roundToInt())
    }

    @Test
    fun `a phone that stands has the clock with its dial`() = assertEquals("", wrongIn(standing) { if (wheels().isEmpty()) emptyList() else listOf("has wheels") })

    @Test
    fun `half of the screen and a phone lying down have two wheels`() = assertEquals("", wrongIn(low) {
        listOfNotNull(
            "has ${wheels().size} wheels".takeIf { wheels().size != 2 },
            "has wheels with no room for the numbers beside the one picked".takeIf { wheels().any { it.size.height < 119 * dp } },
        )
    })

    /** The line between two apps can be dragged, so half of the screen may be more than half. */
    @Test
    fun `whatever height the window has, the clock is whole in it`() = assertEquals("", wrongIn((440..560 step 40).map { 384 to it }, sizes = listOf(1f)))

    @Test
    fun `a finger on the wheels picks the time`() {
        open(width = 384, height = 400)
        ask(7, 30)
        finger(wheel("Horas"), -52f)
        finger(wheel("Minutos"), 52f)
        assertEquals("8 horas", says("Horas"))
        assertEquals("29 minutos", says("Minutos"))
        tap("OK")
        assertEquals(8 to 29, picked)
    }

    /** It moves a wheel by its values, and hears each. */
    @Test
    fun `a screen reader picks the time with the wheels`() {
        open(width = 384, height = 400)
        ask(23, 59)
        fun next(name: String) {
            val at: ProgressBarRangeInfo = wheel(name).config[SemanticsProperties.ProgressBarRangeInfo]
            wheel(name).config[SemanticsActions.SetProgress].action!!(at.current + 1)
            settle(600)
        }
        assertEquals("23 horas", says("Horas"))
        assertEquals("59 minutos", says("Minutos"))
        next("Horas")
        next("Minutos")
        assertEquals("0 horas", says("Horas"))
        assertEquals("0 minutos", says("Minutos"))
        tap("OK")
        assertEquals(0 to 0, picked)
    }

    @Test
    fun `the wheels go by AM and PM`() {
        open(width = 384, height = 400)
        for ((at, shown) in listOf(0 to "12 horas", 7 to "7 horas", 12 to "12 horas", 19 to "7 horas")) {
            picked = null
            ask(at, 5, twelve = true)
            assertEquals("$at", shown, says("Horas"))
            tap("OK")
            assertEquals("untouched", at to 5, picked)
            tap(if (at < 12) "PM" else "AM")
            tap("OK")
            assertEquals("the other half of the day", (at + 12) % 24 to 5, picked)
        }
    }

    @Test
    fun `its title is there wherever the wheels can spare the room`() {
        open(width = 384, height = 400)
        ask(7, 30)
        assertTrue("half of the screen", titled())
        open(width = 609, height = 260)
        ask(7, 30)
        assertFalse("lying down with the largest zoom, under Android's bars", titled())
    }
}
