package club.touchtech.openmemeband.ui.overview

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
    private fun everything(all: String, changed: String, how: String): List<String> {
        val found = mutableListOf<String>()
        fun look(where: Any) = still().let { it + badTips(it) }.forEach { found += "$where: $it" }
        go(Tab.HEALTH)
        assertSees(how)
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

    @Test
    fun `nine weeks of everything are whole in the largest letters and on the narrowest screen`() {
        atHour(14)
        daysOff()
        life.whole()
        life.others(listOf(life.other("body_temp", 0, 38.6, time = "13:20")))
        var found = ""
        atEach(sizes.takeLast(2)) { size ->
            found += everything("Ver todos os números comparados", "Mostrar só o que mudou", "Como é calculado").joinToString("") { "$size $it\n" }
        }
        another()
        atEach(sizes.takeLast(1), "en-rUS") { found += everything("See all compared numbers", "Show only what changed", "How this is worked out").joinToString("") { "in English $it\n" } }
        assertEquals("", found)
    }
}
