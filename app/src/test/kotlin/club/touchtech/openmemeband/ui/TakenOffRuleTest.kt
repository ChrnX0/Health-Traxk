package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The rule "when I take the band off". A Band 10 never tells the app that it left the wrist, and has a setting of its own to keep
 * quiet there (docs/protocol/spec-band-settings-extra.md §8), so the rule isn't offered with it.
 */
class TakenOffRuleTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    @After
    fun leaveTheBand() = band.disconnect()

    private fun start(vararg rules: AutomationRule, model: String = SimulatedBand.BAND_10) {
        open(width = 384)
        band.connect(model = model)
        settle(1500)
        app.features.automations.edit { rules.toList() }
        go(Route.Automations)
    }

    private fun assertNotSees(text: String) = assertFalse("'$text' is on screen: ${texts()}", sees(text))

    /** Taps the first of the words of a rule that can be changed. */
    private fun tapWord() {
        able("a word") { inFront().first { it.config.getOrNull(SemanticsProperties.LinkTestMarker) != null } }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    @Test
    fun `a Band 10 is offered every rule but that one`() {
        start()
        assertSees("Quando eu dormir")
        assertNotSees(TAKEN_OFF)
        tap("Quando eu dormir, deixe passar só chamadas.")
        assertSees("Em teste")
        tap("Nova regra")
        assertSees("Quando eu começar um treino")
        assertNotSees(TAKEN_OFF)
    }

    @Test
    fun `a rule can't be changed into that one either`() {
        start(FELL_ASLEEP)
        assertSees("Quando eu dormir")
        tapWord()
        assertSees("começar um treino")
        assertNotSees("tirar a pulseira")
    }

    @Test
    fun `with a Band 10 only sleep has to be proven`() {
        start(FELL_ASLEEP)
        assertSees("Durma três noites")
        assertNotSees("carregue a pulseira")
    }

    @Test
    fun `one from before says why it never acts, and what does the same`() {
        start(OFF)
        assertSees(TAKEN_OFF)
        assertSees(REASON)
        assertNotSees("Em teste")
        assertNotSees("Durma três noites")
        tapWord()
        assertSees("começar um treino")
        tap("Fechar painel")
        tap("Abrir")
        assertSees("Sem avisos na pulseira quando ela está fora do corpo")
    }

    @Test
    fun `one from before that is off says only that`() {
        start(OFF.copy(enabled = false))
        assertSees("Desligada.")
        assertNotSees(REASON)
    }

    @Test
    fun `another band is offered it, and has to prove that it tells`() {
        start(model = SimulatedBand.ANOTHER)
        tap("Quando eu tirar a pulseira, não deixe passar nada.")
        assertSees("Em teste")
        assertSees("carregue a pulseira três vezes")
        assertNotSees(REASON)
    }

    @Test
    fun `the search says why it is missing`() {
        start()
        back()
        tap("Controle")
        type("Buscar qualquer ajuste", "tirar a pulseira")
        assertSees(REASON)
    }

    private companion object {
        const val TAKEN_OFF = "Quando eu tirar a pulseira"
        const val REASON = "não avisa o app quando sai do pulso"
        val FELL_ASLEEP = AutomationRule("sleep", Trigger.FellAsleep, Action.LetThrough(Audience.CALLS))
        val OFF = AutomationRule("off", Trigger.TookOff, Action.LetThrough(Audience.NOBODY))
    }
}
