package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fat and lean mass, the zones of the heart, the light of a day, the stress and the stages of the sleep are all parts of a whole, with a bar and
 * a line for each part. Every page drew the lines by itself: the colour as large as 12 or 14 dp, on the first line or in the middle of two, and
 * the figure in letters of 15, 18 or none.
 */
class PartsOfAWholeTest : WholeTexts() {
    private fun SemanticsNode.laid() = mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.first()

    private fun TextLayoutResult.letters(): Pair<TextUnit, Int?> = layoutInput.style.run { fontSize to fontWeight?.weight }

    /** What the card called [title] writes, text by text, or the whole page when it has none. */
    private fun card(title: String?): List<SemanticsNode> {
        title?.let(::assertSees)
        val all = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && inWindow(it) }
        return if (title == null) all else all.dropWhile { words(it) != title }
    }

    /** What is unlike in the lines of the parts called [names]. What is said right after a name is a number, which tells it from the same word elsewhere. */
    private fun unlike(title: String?, figure: Regex?, vararg names: String): List<String> {
        val said = card(title)
        val drawn = screen()
        return names.flatMap { name ->
            val at = said.indices.firstOrNull { i -> words(said[i]) == name && said.drop(i + 1).take(2).any { next -> words(next).any(Char::isDigit) } }
                ?: return@flatMap listOf("$title: no part is called '$name' in ${said.take(60).map(::words)}")
            val (node, laid) = said[at] to said[at].laid()
            val dp = node.layoutInfo.density.density
            val mark = drawn.iconBeside(node, wide = 16f)
            val (tall, off) = (mark.last - mark.first + 1) / dp to ((mark.first + mark.last + 1) / 2f - node.boundsInRoot.top - (laid.getLineTop(0) + laid.getLineBottom(0)) / 2) / dp
            val number = figure?.let { said.drop(at + 1).first { next -> it.matches(words(next)) } }
            listOfNotNull(
                "its name has letters of ${laid.letters()}".takeIf { laid.letters() != 15.sp to 700 },
                "its colour is ${tall.roundToInt()} dp tall".takeIf { abs(tall - 12) > 0.6f },
                "its colour stands $off dp from the middle of the line of its name".takeIf { abs(off) > 1 },
                number?.let { "'${words(it)}' has letters of ${it.laid().letters()}" }?.takeIf { number.laid().letters() != 17.sp to 700 },
            ).map { "${title ?: "the page"}, $name: $it" }
        }
    }

    @Test
    fun `a part of a whole looks alike on every page`() {
        aDay()
        lit()
        val run = at(12, 0, today.minusDays(1))
        val store = app.features.health.store
        store.putDone(run, 1, 1_800, 5_000)
        store.putSamples(run, (0..60).map { HealthStore.Sample(run + it * 30, 100 + it, null, null) })
        for ((back, kilos) in listOf(20L to 82.0, 1L to 80.0)) {
            val t = at(7, 10, today.minusDays(back))
            store.putExternal(listOf("weight" to kilos, "body_fat" to 27.0).map { (kind, value) -> ExternalRow("$kind$back", kind, t, t, null, value, app = "com.gym") }, 1)
        }
        show()
        val found = mutableListOf<String>()
        go(Route.LightMovement(today))
        found += unlike("Quanto de cada luz", Regex("(\\d+h )?\\d+m|\\d+ min"), "Escuro ou penumbra", "Luz fraca", "Luz média", "Luz forte")
        go(Route.MetricDetail(Metric.STRESS, today, Period.DAY))
        found += unlike("Tempo em cada nível de estresse", Regex("\\d+%"), "Relaxado", "Leve", "Moderado", "Alto")
        go(Route.TrainingWeeks())
        found += unlike("Tempo em cada zona", Regex("\\d+%"), "Zona 1", "Zona 2")
        go(Route.OtherAppMetric("weight"))
        found += unlike("Gordura e massa magra", Regex("\\d+,\\d kg"), "Gordura", "Massa magra")
        go(Route.Sleep(today, Period.WEEK))
        found += unlike("Médias por estágio", null, "Profundo", "Leve", "REM", "Acordado")
        go(Route.Sleep(today, Period.DAY))
        assertSees("Acordado")
        found += unlike(null, null, "Profundo", "Leve", "REM", "Acordado")
        assertEquals("", found.joinToString("\n"))
    }

    /** "1 cochilo · 40 min" stood in the letters of a figure, where the other cards of a month have a number, and under it was room for how many. */
    @Test
    fun `the naps of a month are told as its other figures are`() {
        aDay()
        show()
        go(Route.Sleep(today, Period.MONTH))
        assertUnder("Cochilos e outros períodos de sono", "40 min")
        val said = card("Cochilos e outros períodos de sono").take(3)
        assertEquals(listOf("40 min", "1 cochilo"), said.drop(1).map(::words))
        assertTrue("the count is as large as the time", said[2].laid().letters().first < said[1].laid().letters().first)
    }
}
