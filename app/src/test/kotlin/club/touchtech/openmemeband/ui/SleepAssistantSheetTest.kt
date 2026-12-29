package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.SleepAssistantProvider.CLAUDE
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sheet that asks an assistant about a night, without a network: what it keeps, what it tells before anything is sent, and where it says what went wrong. */
class SleepAssistantSheetTest : WholeTexts() {
    private val key = "Chave de API do Claude"

    private fun opened(kept: String? = null) {
        aDay()
        show()
        if (kept != null) AssistantVault.save(app, CLAUDE, kept)
        go(Route.Sleep())
        tap("Perguntar sobre esta noite")
    }

    /** The switch said that the key is saved, and what was saved was still the older one. */
    @Test
    fun `a key typed over the one that was kept takes its place`() {
        opened(kept = "an-older-key")
        type(key, "a-newer-key")
        tap("Enviar para Claude")
        assertTrue("${AssistantVault.load(app, CLAUDE)}", await { AssistantVault.load(app, CLAUDE) == "a-newer-key" })
    }

    /** From then on the field has an eye, which would show it to whoever holds the phone. */
    @Test
    fun `a key that is kept no longer is gone from its field too`() {
        opened(kept = "an-older-key")
        assertTrue("the key that was kept isn't used", typed(key).isNotEmpty())
        tap("Salvar a chave neste celular")
        assertTrue(await { !AssistantVault.hasKey(app, CLAUDE) })
        assertEquals("", typed(key))
        assertTrue(sees("Mostrar: $key"))
    }

    @Test
    fun `a key that was typed just now stays, to be used once`() {
        opened(kept = "an-older-key")
        type(key, "a-newer-key")
        tap("Salvar a chave neste celular")
        assertTrue(await { !AssistantVault.hasKey(app, CLAUDE) })
        assertEquals("a-newer-key".length, typed(key).length)
    }

    /** It stood under the button, with two more buttons under it, and the answer too. */
    @Test
    fun `what went wrong stands where the button was, which works again`() {
        opened()
        type(key, "a-made-up-key")
        tap("Enviar para Claude")
        assertSees("Não foi possível obter a resposta.")
        val said = parts().first { "Não foi possível obter a resposta" in words(it) }.boundsInRoot
        val send = find("Enviar para Claude", ::inFront) { SemanticsActions.OnClick in it.config }
        assertTrue("$said and the button ${send.boundsInRoot}", said.bottom <= send.boundsInRoot.top)
        assertFalse("nothing can be asked again", SemanticsProperties.Disabled in send.config)
    }

    /** Android writes "/" as "\/" in JSON, so whoever looked at the data before they went read "health-traxk\/sleep-relative\/v1", and it went so. */
    @Test
    fun `the data to look at before they are sent have no marks before their slashes`() {
        opened()
        tap("Conferir dados que serão enviados")
        fun data() = typed("Dados a enviar (você pode editar)").also { assertFalse(it, "\\" in it) }
        assertTrue(data(), "health-traxk/sleep-relative/v1" in data())
        tap("Frequência cardíaca")
        assertTrue(data(), "health-traxk/sleep-relative/v1" in data() && "mean_heart_rate_bpm" !in data())
        tap("Não dizer de onde vieram os dados")
        assertTrue(data(), "health-traxk/sleep-relative/v1" in data() && "band_sync" !in data())
        tap("Incluir datas e horários exatos")
        assertTrue(data(), "health-traxk/sleep/v1" in data())
    }

    /** The answer may be six times as long as was told here. */
    @Test
    fun `what a question may cost counts the longest answer that it allows`() {
        opened()
        val told = texts().first { it.startsWith("Custo estimado") }
        assertTrue(told, Regex("""Custo estimado: até US\$ 0,\d\d \([\d.]+ tokens de entrada e até 6\.000 de saída\)""").matches(told))
    }
}
