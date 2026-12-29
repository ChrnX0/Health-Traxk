package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.style.TextAlign
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.health.SentinelMorning
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.SelfTrial
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The texts of a card begin where its title does. A row that is further in has a ground of its own, which shows why. */
class RowsLineUpTest : WholeTexts() {
    private fun node(text: String): SemanticsNode {
        fun there() = parts().firstOrNull { SemanticsActions.GetTextLayoutResult in it.config && words(it) == text }
        assertTrue("nothing says just '$text': ${texts().distinct().take(80)}", await { there() != null })
        return there()!!
    }

    /** Where [text] begins, in dp. */
    private fun left(text: String): Float = node(text).let { it.boundsInRoot.left / it.layoutInfo.density.density }

    /** The colour that [text] stands on. */
    private fun Bitmap.under(text: String): Int = node(text).boundsInRoot.let { getPixel((it.left - 4).toInt(), it.center.y.toInt()) }

    private fun assertOnItsOwn(card: String, vararg rows: String) {
        assertSees(card)
        val page = screen()
        for (row in rows) assertNotEquals("nothing sets '$row' apart from its card", page.under(card), page.under(row))
    }

    @Test
    fun `the switches of a finding begin where its title does`() {
        aDay()
        SentinelMorning.setEnabled(app, true)
        val plan = SelfTrial.plan(NightMetric.SLEEP_MINUTES, today.toEpochDay() - 3, SelfTrial.MIN_BLOCKS, 1, 7)
        DiscoveryStore.save(app, DiscoveryStore.Trial("t", "caffeine", plan))
        show()
        go(Route.Discoveries)
        assertEquals(left("Noites em que o corpo estava sob esforço"), left("Avisar de manhã"))
        assertEquals(left("Teste em mim"), left("Segui o plano"))
    }

    @Test
    fun `a switch inside a card has a ground of its own`() {
        show()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertOnItsOwn("Resumo matinal", "Tempo de sono", "Horário de dormir", "Qualidade do registro", "Só a linha principal")
        assertOnItsOwn("O que conta na sua recuperação", "VFC da noite", "Pontuação do sono")
        assertOnItsOwn("Alertas pessoais", "VFC baixa para você")
        tap("VFC baixa para você")
        assertOnItsOwn("Alertas pessoais", "Das", "Até")
        go(Route.SettingsSub(SettingsPage.DIAGNOSTICS))
        assertOnItsOwn("Mostrar", "Registro do app")
        go(Route.PhotoFace)
        assertOnItsOwn("Tamanho", "Hora na tela sempre ativa")
    }

    @Test
    fun `the name of a choice begins where the title of its card does`() {
        show()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        for (name in listOf("Temas", "Frequência")) assertEquals(name, left("Resumo matinal"), left(name))
        assertEquals(left("Alertas pessoais"), left("O que conta na sua recuperação"))
    }

    @Test
    fun `the best day has the same card for energy as for stress`() {
        aDay()
        show()
        go(Route.MetricDetail(Metric.STRESS, period = Period.WEEK))
        assertSees("Dia com menor estresse")
        val calmest = screen().under("Dia com menor estresse")
        go(Route.MetricDetail(Metric.ENERGY, period = Period.WEEK))
        assertSees("Dia mais carregado")
        assertEquals(calmest, screen().under("Dia mais carregado"))
    }

    /** "Lista principal" began 4 dp further in than "Apps na pulseira" over it, as if the card were the page, and "Raramente usados" 4 dp further than the apps under it. */
    @Test
    fun `the names of the lists in a card begin where its other texts do`() {
        show()
        go(Route.BandWidgets)
        val inside = 32f
        assertSees("Fora da pulseira")
        for (name in listOf("Fica na pulseira", written().first { it.startsWith("Na pulseira ·") }, "Fora da pulseira")) assertEquals(name, inside, left(name))
        go(Route.BandLayout)
        for (name in listOf("Apps na pulseira", "Lista principal", "Oculto")) assertEquals(name, inside, left(name))
        assertEquals("the rows of a list begin 16 dp from its edge", inside + 16, left("Raramente usados"))
    }

    /** Nobody knew the face yet, and its tile kept the room for it: the note stood 10 dp further under the title than in "Alarmes". */
    @Test
    fun `the two tiles of Controle say alike that the band is away`() {
        show()
        band.disconnect()
        go(Tab.BAND)
        val far = listOf("Alarmes", "Mostradores e apps").map { name ->
            val title = node(name)
            val tile = generateSequence(title) { it.parent }.first { SemanticsActions.OnClick in it.config }
            val note = all(tile).filter { SemanticsActions.GetTextLayoutResult in it.config }.last()
            assertEquals("Conecte para consultar", words(note))
            (note.boundsInRoot.top - title.boundsInRoot.bottom) / title.layoutInfo.density.density
        }
        assertEquals(far[0], far[1], 0.5f)
    }

    /** The way to the strength log stood under "Humor", between the moods and what the band has. */
    @Test
    fun `the strength log is no mood`() {
        show()
        go(Route.TraxkBand)
        assertSees("Registro de força")
        val said = written()
        assertTrue("$said", said.indexOf("Registro de força") in 0 until said.indexOf("Humor"))
    }

    /** Its text began at the side of the page, and the button under it stood in the middle. */
    @Test
    fun `what the page of the rules by app says without apps stands over its button`() {
        show()
        go(Route.AppRulesList)
        val (text, button) = node("Primeiro escolha os apps para definir regras para cada um.") to node("Escolher apps")
        assertEquals(TextAlign.Center, laid(words(text)).layoutInput.style.textAlign)
        assertEquals(button.boundsInRoot.center.x, text.boundsInRoot.center.x, 2f)
    }

    @Test
    fun `the lists of faces and of apps have titles like any other`() {
        show()
        go(Route.FacesApps)
        for (title in listOf("Mostradores", "Apps da pulseira")) assertTrue("$title isn't a title", SemanticsProperties.Heading in node(title).config)
        assertEquals(colour("Mostradores e apps"), colour("Mostradores"))
    }
}
