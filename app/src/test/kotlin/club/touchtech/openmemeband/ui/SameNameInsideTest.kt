package club.touchtech.openmemeband.ui

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.control.ControlCatalog
import club.touchtech.openmemeband.ui.control.Opens
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whoever presses a name looks for it on what opens, and without it wonders what was pressed: "Planejar" opened "Calendário de treino", "Compartilhar
 * registros" the "Relatório de diagnóstico", and "Enviar rotas do Google Maps" the page "Navegação".
 */
class SameNameInsideTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    @After
    fun disconnect() = band.disconnect()

    /** Of the page or the sheet in front. */
    private fun title() = inFront().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }.orEmpty()

    /** "treino" and "treinos" are one word. That "de" stands in both names says nothing. */
    private fun String.telling() = split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 3 }.map { it.lowercase().take(5) }.toSet()

    private fun stranger(door: String, page: String) = "'$door' opens '$page'".takeIf { door.telling().none { it in page.telling() } }

    /** Of a page that several rows lead to, each is one of its settings, and the page has a name for all of them. */
    private fun rows(language: String) {
        open(language)
        band.connect()
        settle(1500)
        val alone = ControlCatalog.items.filter { it.listed }.mapNotNull { row -> (row.opens as? Opens.Screen)?.let { it.route to row } }
            .groupBy({ it.first }, { it.second }).filterValues { it.size == 1 }.mapValues { it.value.single() }
        assertTrue("only ${alone.size} rows", alone.size > 20)
        val strangers = alone.mapNotNull { (route, row) ->
            go(route)
            stranger(activity.getString(row.title), title()).also { back() }
        }
        assertEquals("", strangers.joinToString("\n"))
    }

    private class Door(@StringRes val words: Int, val stands: Navigator.() -> Unit)

    private val doors = listOf(
        R.string.ux_tool_breathe to Tab.TODAY, R.string.ux_tool_symptom to Tab.TODAY, R.string.ux_tool_rest to Tab.TODAY,
        R.string.ux_workouts_plan to Tab.WORKOUTS, R.string.ux_workouts_strength to Tab.WORKOUTS, R.string.ux_workouts_zones to Tab.WORKOUTS,
        R.string.records_title to Tab.WORKOUTS,
    ).map { (words, tab) -> Door(words) { select(tab) } } + listOf(
        R.string.wc_add to Route.WorldClocks, R.string.cpap_enter to Route.Cpap,
        R.string.prof_edit to Route.SettingsSub(SettingsPage.PROFILE), R.string.traxk_report_title to Route.SettingsSub(SettingsPage.DEVELOPER),
        R.string.traxk_tip_title to Route.SettingsSub(SettingsPage.GUIDANCE),
    ).map { (words, page) -> Door(words) { select(Tab.TODAY); push(page) } }

    private fun doors(language: String) {
        open(language, height = 7000)
        band.connect()
        settle(1500)
        val strangers = doors.mapNotNull { door ->
            door.stands(ViewModelProvider(activity)[Navigator::class.java])
            settle(1500)
            val words = activity.getString(door.words)
            runCatching { tap(words) }.exceptionOrNull()?.let { return@mapNotNull "nothing is called '$words': ${it.message?.take(120)}" }
            settle(900)
            stranger(words, title())
        }
        assertEquals("", strangers.joinToString("\n"))
    }

    @Test
    fun `a row of Controle has a word of the page that it opens`() = rows("pt-rBR")

    @Test
    fun `a row of Control has a word of the page that it opens`() = rows("en-rUS")

    @Test
    fun `a button has a word of what it opens`() = doors("pt-rBR")

    @Test
    fun `a button has a word of what it opens in English too`() = doors("en-rUS")
}
