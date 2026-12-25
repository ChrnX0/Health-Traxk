package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the texts of a page begin: those on the page itself with the titles of its sections, and the words of a text button with the texts around it. */
class PageMarginTest : WholeTexts() {
    private var loose = 0
    private var buttons = 0

    private val SemanticsNode.dp get() = layoutInfo.density.density
    private val SemanticsNode.left get() = boundsInRoot.left / dp

    private fun SemanticsNode.isCentred() = mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }
        .any { it.layoutInput.style.textAlign == TextAlign.Center }

    /** Whether one colour lies on the line of [y] from [from] to [to]. */
    private fun Bitmap.plain(from: Float, to: Float, y: Float): Boolean {
        val line = y.toInt().coerceIn(0, height - 1)
        return (from.toInt() + 1 until to.toInt() - 1).all { getPixel(it, line) == getPixel(from.toInt(), line) }
    }

    /** What a finger presses with [text] alone, 8 to 16 dp beside its words, and with no ground or outline of its own. */
    private fun Bitmap.buttonOf(text: SemanticsNode): SemanticsNode? = generateSequence(text.parent) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }?.takeIf { b ->
        text.left - b.left in 8f..16f && all(b).count { SemanticsActions.GetTextLayoutResult in it.config } == 1 && plain(b.boundsInRoot.left - 3 * b.dp, text.boundsInRoot.left, b.boundsInRoot.center.y)
    }

    private fun astray(where: String): List<String> {
        val page = screen()
        val texts = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && inWindow(it) && it.boundsInRoot.height > 2 }
        val (inButton, others) = texts.partition { page.buttonOf(it) != null }
        // On the bare page, close to its edge.
        val bare = others.filter { it.left in 6f..30f && !it.isCentred() && page.plain(2f, it.boundsInRoot.left, it.boundsInRoot.top + 8 * it.dp) }
        // The first button of its line, and not what stands beside another.
        val starts = inButton.filter { b -> inButton.none { it.left < b.left && abs(it.boundsInRoot.center.y - b.boundsInRoot.center.y) < 8 * b.dp } && b.left < page.width / b.dp / 2 }
        // The box over a button is as good a line as a text: a card may hold nothing else.
        val lines = (others + parts().filter { SemanticsActions.OnClick in it.config && inWindow(it) }).map { it.left }
        loose += bare.size
        buttons += starts.size
        return bare.filter { it.left != 20f }.map { "$where: '${words(it).take(60)}' at ${it.left}" } +
            starts.filter { b -> lines.none { abs(it - b.left) < 1 } }.map { "$where: the button '${words(it)}' at ${it.left}" }
    }

    @Test
    fun `the texts of a page begin where the titles of the sections do, and the words of a text button with the texts around it`() {
        aDay()
        lit()
        app.putSession(at(12, 0), "Supino" to "8x60 5x72.5 12")
        show()
        val data = listOf(
            Route.Sleep(), Route.Sleep(period = Period.WEEK), Route.Sleep(period = Period.MONTH), Route.Records, Route.Discoveries, Route.Explorer, Route.StrengthLog, Route.StrengthExercises, Route.MuscleSets,
            Route.StrengthExercise("Supino"), Route.TrainingCalendar, Route.SportZones, Route.Symptoms, Route.Breathing, Route.RibbonField, Route.TrainingWeeks(), Route.LightMovement(today),
            Route.ActiveMinutes(today), Route.Workout(at(18, 10)), Route.OtherAppMetric("weight"), Route.CpapNight(LocalDate.of(2025, 12, 28)),
        ) + Metric.entries.flatMap { m -> listOf(Period.DAY, Period.WEEK, Period.MONTH).map { Route.MetricDetail(m, period = it) } }
        val wrong = Tab.entries.flatMap { tab ->
            go(tab)
            settle(1000)
            astray("$tab")
        } + (data + CONTROL_PAGES).flatMap { route ->
            go(route)
            settle(300)
            astray("$route").also { back() }
        }
        assertEquals("", wrong.joinToString("\n"))
        assertTrue("only $loose texts on a page and $buttons text buttons", loose > 100 && buttons > 5)
    }
}
