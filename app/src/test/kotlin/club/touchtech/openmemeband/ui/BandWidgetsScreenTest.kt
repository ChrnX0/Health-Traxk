package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The widgets beside the band's watch face: put there, taken off and moved from the phone. */
class BandWidgetsScreenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val factory = listOf("Estatísticas de hoje", "Frequência cardíaca", "Esta semana", "Sono")

    private fun openConnected(height: Int = 3600) {
        open(height = height)
        band.connect()
        settle(1500)
    }

    private fun openWidgets(height: Int = 3600) {
        openConnected(height)
        go(Route.BandWidgets)
        assertSees("Na pulseira · 4 de 8")
        assertSees("Passos hoje")
    }

    /** The names of the rows that are [state], from the top. */
    private fun switches(state: ToggleableState) =
        nodes().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) == state }.map { it.config[SemanticsProperties.Text].first().text }

    private fun switch(name: String) = find(name) { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }

    private fun press(name: String) {
        switch(name).config[SemanticsActions.OnClick].action?.invoke()
        settle(300)
    }

    private fun canPress(name: String) = switch(name).config.getOrNull(SemanticsProperties.Disabled) == null

    private fun canTap(button: String) = find(button) { SemanticsActions.OnClick in it.config }.config.getOrNull(SemanticsProperties.Disabled) == null

    /** Moves a row as a screen reader does it. */
    private fun move(action: String) {
        fun of(n: SemanticsNode) = n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().firstOrNull { it.label == action }
        of(find("") { of(it) != null })!!.action()
        settle(300)
    }

    private fun save() {
        tap("Salvar")
        assertSees("Widgets: a pulseira confirmou.")
    }

    @Test
    fun `those on the band come in its order, and the others below`() {
        openWidgets()
        assertEquals(factory, switches(ToggleableState.On))
        val others = switches(ToggleableState.Off)
        assertEquals(listOf("Passos hoje", "Calorias hoje", "Movimento", "Em pé hoje", "Frequência cardíaca atual"), others.take(5))
        assertEquals(27, others.size)
        // The app it belongs to, where it isn't called the same: the forecast has three, and the stopwatch says its own name once.
        assertEquals(3, texts().count { it.endsWith(" Clima") })
        assertEquals(listOf("Cronômetro"), texts().filter { "Cronômetro" in it })
    }

    @Test
    fun `one put on the band goes after the others`() {
        openWidgets()
        press("Música")
        assertSees("Na pulseira · 5 de 8")
        assertSees(UNSAVED)
        assertEquals("before it is saved", factory, band.widgets.names)
        save()
        assertEquals(factory + "Música", band.widgets.names)
        assertGone(UNSAVED)
        assertEquals(factory + "Música", switches(ToggleableState.On))
    }

    @Test
    fun `one taken off leaves the rest as they were`() {
        openWidgets()
        press("Frequência cardíaca")
        save()
        assertEquals(listOf("Estatísticas de hoje", "Esta semana", "Sono"), band.widgets.names)
        assertTrue("Frequência cardíaca" in switches(ToggleableState.Off))
    }

    @Test
    fun `all of them can be taken off`() {
        openWidgets()
        factory.forEach(::press)
        assertSees("Na pulseira · 0 de 8")
        assertSees("Nenhum")
        save()
        assertEquals(emptyList<String>(), band.widgets.names)
    }

    @Test
    fun `a band that wants one there keeps the last`() {
        band.widgets.min = 1
        openWidgets()
        factory.dropLast(1).forEach(::press)
        assertFalse(canPress("Sono"))
        press("Música")
        assertTrue(canPress("Sono"))
        press("Sono")
        save()
        assertEquals(listOf("Música"), band.widgets.names)
    }

    @Test
    fun `moving them changes their order on the band`() {
        openWidgets()
        move("Mover Sono para cima")
        move("Mover Sono para cima")
        move("Mover Estatísticas de hoje para baixo")
        save()
        assertEquals(listOf("Sono", "Estatísticas de hoje", "Frequência cardíaca", "Esta semana"), band.widgets.names)
    }

    @Test
    fun `with eight on the band another fits only when one leaves`() {
        openWidgets()
        listOf("Passos hoje", "Calorias hoje", "Movimento").forEach(::press)
        assertFalse(sees(FULL))
        press("Em pé hoje")
        assertSees(FULL)
        assertFalse(canPress("Música"))
        assertTrue(canPress("Movimento"))
        press("Movimento")
        assertGone(FULL)
        press("Música")
        save()
        assertEquals(factory + listOf("Passos hoje", "Calorias hoje", "Em pé hoje", "Música"), band.widgets.names)
    }

    @Test
    fun `undoing before saving leaves the band alone`() {
        openWidgets()
        press("Música")
        press("Sono")
        assertSees(UNSAVED)
        tap("Desfazer")
        assertGone(UNSAVED)
        assertEquals(factory, switches(ToggleableState.On))
        assertFalse("2/84" in band.commands)
    }

    @Test
    fun `what is being changed outlives a dropped connection and a turned phone`() {
        openWidgets()
        press("Música")
        band.disconnect()
        assertSees("Widgets: Estatísticas de hoje, Frequência cardíaca, Esta semana, Sono")
        assertSees(UNSAVED)
        assertFalse("nowhere to save it", canTap("Salvar"))
        band.connect()
        assertSees("Na pulseira · 5 de 8")
        rotate()
        assertSees("Na pulseira · 5 de 8")
        assertSees(UNSAVED)
        save()
        assertEquals(factory + "Música", band.widgets.names)
    }

    @Test
    fun `one changed on the wrist since is not written over`() {
        openConnected()
        band.widgets.shown = listOf(0x150001, 0xc0001)
        go(Route.BandWidgets)
        assertSees("Na pulseira · 2 de 8")
        press("Sono")
        save()
        assertEquals(listOf("Música"), band.widgets.names)
    }

    @Test
    fun `a band that keeps its own is shown as it is`() {
        openWidgets()
        band.writes = Answers.YES_BUT_KEEPS
        press("Música")
        tap("Salvar")
        assertSees("A pulseira ficou com outro valor")
        assertSees("Na pulseira · 4 de 8")
        assertGone(UNSAVED)
    }

    /** On a phone the list goes on far below, and the line that says how it ended with it. */
    @Test
    fun `a band that says no is told where it is seen`() {
        openWidgets(height = 900)
        band.writes = Answers.NO
        press("Música")
        tap("Salvar")
        assertSees("Widgets: a pulseira recusou e manteve o valor anterior.")
        assertSees("Na pulseira · 4 de 8")
    }

    @Test
    fun `without the list of the others, those on the band can still be changed`() {
        band.deafTo += "2/85"
        openConnected()
        go(Route.BandWidgets)
        assertSees(NO_OTHERS)
        assertEquals(factory, switches(ToggleableState.On))
        press("Sono")
        save()
        assertEquals(factory - "Sono", band.widgets.names)
        band.deafTo -= "2/85"
        tap("Tentar novamente")
        assertSees("Passos hoje")
        assertGone(NO_OTHERS)
        assertTrue("Sono" in switches(ToggleableState.Off))
    }

    @Test
    fun `one that the band gives no name to goes by its number`() {
        band.widgets.shown = listOf(0x130001, 0x990003)
        openConnected()
        go(Route.BandWidgets)
        assertSees("Na pulseira · 2 de 8")
        assertEquals(listOf("Estatísticas de hoje", "Widget 153-3"), switches(ToggleableState.On))
    }

    @Test
    fun `Controle says which are on the band, and drops the seal once it kept a change`() {
        openConnected()
        tap("Controle")
        type("Buscar qualquer ajuste", "widgets")
        fun row() = texts().firstOrNull { it.startsWith("Widgets ") }.orEmpty()
        assertTrue("${texts()}", await { "Estatísticas de hoje, Frequência cardíaca, Esta semana, Sono" in row() })
        assertTrue(row(), "em teste" in row())
        go(Route.BandWidgets)
        press("Esta semana")
        save()
        back()
        assertTrue("${texts()}", await { "Estatísticas de hoje, Frequência cardíaca, Sono" in row() })
        assertFalse(row(), "em teste" in row())
    }

    @Test
    fun `a change can be undone later`() {
        openWidgets()
        press("Sono")
        press("Música")
        save()
        assertEquals(listOf("Estatísticas de hoje", "Frequência cardíaca", "Esta semana", "Música"), band.widgets.names)
        go(Route.ControlHistory)
        assertSees("Esta semana, Sono → Estatísticas de hoje")
        tap("Desfazer")
        assertTrue("${band.widgets.names}", await { band.widgets.names == factory })
    }

    @Test
    fun `the buttons stand beside the title, and under it when large text would split its words`() {
        for ((fontScale, under) in listOf(1f to false, 1.5f to true)) {
            open(fontScale = fontScale, width = 384)
            band.connect()
            settle(1500)
            for (route in listOf(Route.BandWidgets, Route.BandLayout)) {
                go(route)
                flip(0)
                assertSees("Salvar")
                assertEquals("$route", emptyList<String>(), brokenWords() + cutTexts())
                val title = nodes().first { SemanticsProperties.Heading in it.config }.boundsInRoot
                val save = find("Salvar") { SemanticsActions.OnClick in it.config }.boundsInRoot
                val page = nodes().first { words(it) == UNSAVED }.boundsInRoot
                assertEquals("$route, $fontScale: $title $save", under, save.top >= title.bottom)
                assertTrue("$route, $fontScale: $save $page", page.top >= save.bottom)
            }
        }
    }

    private companion object {
        const val UNSAVED = "As alterações só vão para a pulseira quando você salvar"
        const val FULL = "A pulseira já tem os 8 que cabem. Tire um para pôr outro."
        const val NO_OTHERS = "Ela não disse que outros widgets tem."
    }
}
