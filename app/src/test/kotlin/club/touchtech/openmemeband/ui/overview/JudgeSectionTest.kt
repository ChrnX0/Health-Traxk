package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.health.AskAiPrefs
import club.touchtech.openmemeband.health.AssistantHistoryStore
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What an AI may add to "Recados de hoje", with made answers. */
@RunWith(RobolectricTestRunner::class)
class JudgeSectionTest : RealOverview() {
    private val real = Judge.ask

    @After
    fun realAsk() {
        Judge.ask = real
    }

    @Test
    fun `reads an answer in the asked form and nothing else`() {
        val read = Judge.read("```json\n{\"messages\":[{\"item\":1,\"text\":\" a \",\"why\":\"b\",\"tip\":\"\"}]}\n```")
        assertEquals("a", read?.single()?.text)
        assertEquals("35 min less", Judge.read("{\"messages\":[{\"item\":1,\"text\":\"**35 min** less\",\"why\":\"b\",\"tip\":\"\"}]}")?.single()?.text?.replace('\u00A0', ' '))
        assertNull(Judge.read("I think you sleep little."))
        assertNull(Judge.read("{\"other\":1}"))
        val sent = SleepAssistant.request(
            SleepAssistantProvider.CLAUDE, "m", "p",
            club.touchtech.openmemeband.health.AssistantWording("i", "", "q", "d", ""), Judge.shape(),
        )
        assertEquals("json_schema", sent.getJSONObject("output_config").getJSONObject("format").getString("type"))
    }

    @Test
    fun `shows what will leave, then only the messages that hold`() {
        life.whole()
        AskAiPrefs.setOn(app, true)
        var portrait = ""
        Judge.ask = { _, _, sent, _, _ ->
            portrait = sent
            """{"messages":[{"item":1,"text":"Recado que vale","why":"porque mudou","tip":""},
                {"item":1,"text":"Recado com 987654","why":"x","tip":""}]}"""
        }
        openTab()
        go(Route.DayNotes)
        tap("Perguntar à IA o que merece atenção")
        // Nothing left yet: the sheet shows it first.
        assertSees("O que sai do celular")
        assertSees("[1] ")
        assertEquals("", portrait)
        type("Chave de API do Claude", "sk-ant-test-0000000000")
        tap("Enviar para Claude")
        assertSees("Recado que vale")
        assertSees("O que o app calculou:")
        assertSees("1 recado da IA foi descartado")
        assertEquals(AssistantHistoryStore.CATEGORY_NOTES, AssistantHistoryStore.list(app).single().category)
    }

    @Test
    fun `off by default, with nothing to press to send`() {
        life.whole()
        openTab()
        go(Route.DayNotes)
        assertGone("O que a IA destacaria")
        assertGone("Perguntar à IA o que merece atenção")
        // The switch is on the page of the adjustments, one row away.
        tap("Avisos e IA dos recados")
        assertSees("Explicar com IA")
    }
}
