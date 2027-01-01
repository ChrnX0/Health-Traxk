package club.touchtech.openmemeband.ui.overview

import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.WholeTexts
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Test

/** The tab of the health as a whole and the pages of its areas, with every text whole at any letter size and on the narrowest screen. */
class WholeOverviewTest : WholeTexts() {
    private val life get() = MadeLife(app.features.health.store)

    /** What is wrong with the tab, with all that was compared, and then with each of the areas and its explanation. */
    private fun everything(folds: List<String>, all: String, changed: String, how: String): List<String> {
        val found = mutableListOf<String>()
        fun look(where: Any) = (still() + heldCharts(ifAny = true)).forEach { found += "$where: $it" }
        go(Tab.HEALTH)
        assertSees(how)
        folds.forEach(::tap)
        tap(all)
        look("the tab")
        // With all of them the page goes on below the window.
        tap(changed)
        tap(how)
        look("how the tab is worked out")
        for (area in HealthArea.entries) {
            go(Route.HealthArea(area))
            assertSees(how)
            tap(how)
            look(area)
            back()
        }
        return found
    }

    /** In large letters a figure at the end of a row would leave its words a narrow column. */
    @Test
    fun `the figure of an area stands beside its words, and over them in large letters`() {
        atHour(14)
        daysOff()
        life.whole()
        fun stands(fontScale: Float): String {
            open(height = 9_000, width = 384, fontScale = fontScale)
            go(Tab.HEALTH)
            assertSees("Como é calculado")
            fun place(text: String) = parts().last { words(it) == text && SemanticsActions.GetTextLayoutResult in it.config }.boundsInRoot
            val line = place("VO₂ máximo: bom para sua idade")
            val figure = place("44 ml/kg/min")
            dropScreen()
            return when {
                figure.left > line.left && figure.top < line.bottom -> "beside"
                figure.left == line.left && figure.bottom <= line.top -> "over"
                else -> "$figure and $line"
            }
        }
        assertEquals(listOf("beside", "over"), listOf(1f, 1.5f).map(::stands))
    }

    /** With every part in it: while it is chosen, and as it is read before it is shared. */
    @Test
    fun `the report is whole with all that can go in it`() {
        atHour(14)
        daysOff()
        life.whole()
        life.others(listOf(life.other("body_temp", 0, 38.6, time = "13:20")))
        life.noted(app)
        var found = ""
        fun look(open: String, review: String, sees: String) {
            go(Tab.HEALTH)
            tap(open)
            assertSees(review)
            found += still().joinToString("") { "the choices: $it\n" }
            tap(review)
            assertSees(sees)
            found += still().joinToString("") { "the report: $it\n" }
        }
        atEach(sizes.takeLast(2)) { look("Relatório", "Revisar relatório", "Revise antes de compartilhar") }
        another()
        atEach(sizes.takeLast(1), "en-rUS") { look("Report", "Review report", "Review before sharing") }
        assertEquals("", found)
    }

    @Test
    fun `nine weeks of everything are whole in the largest letters and on the narrowest screen`() {
        atHour(14)
        daysOff()
        life.whole()
        life.others(listOf(life.other("body_temp", 0, 38.6, time = "13:20")))
        var found = ""
        atEach(sizes.takeLast(2)) { size ->
            found += everything(listOf("O que mudou", "O que se recomenda a todo adulto"), "Ver todos os números comparados", "Mostrar só o que mudou", "Como é calculado").joinToString("") { "$size $it\n" }
        }
        another()
        atEach(sizes.takeLast(1), "en-rUS") { found += everything(listOf("What changed", "What every adult is advised"), "See all compared numbers", "Show only what changed", "How this is worked out").joinToString("") { "in English $it\n" } }
        assertEquals("", found)
    }
}
