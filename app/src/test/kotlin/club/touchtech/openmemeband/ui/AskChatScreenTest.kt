package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.ClaudeChat
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.OnPhoneAi
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.overview.MadeLife
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The conversation, with a Claude that the test plays: no network and no real key. */
class AskChatScreenTest : RealApp() {
    private val post = ClaudeChat.post
    private val online = OnPhoneAi.online
    private val sent = mutableListOf<JSONObject>()

    private fun block(type: String, vararg fields: Pair<String, Any>) = JSONObject().put("type", type).apply { fields.forEach { put(it.first, it.second) } }

    private fun replied(stop: String, vararg blocks: JSONObject) = JSONObject().put("stop_reason", stop)
        .put("content", JSONArray().apply { blocks.forEach(::put) })
        .put("usage", JSONObject().put("input_tokens", 1_000).put("output_tokens", 500))

    @Before
    fun play() {
        OnPhoneAi.online = { true }
        ClaudeChat.post = { _, request ->
            sent += request
            if (sent.size == 1) {
                replied("tool_use", block("tool_use", "id" to "t1", "name" to ClaudeChat.TOOL, "input" to JSONObject().put("pergunta", "quanto dormi essa semana?")))
            } else {
                replied("end_turn", block("text", "text" to "Você dormiu menos que o seu normal."))
            }
        }
    }

    @After
    fun asBefore() {
        ClaudeChat.post = post
        OnPhoneAi.online = online
    }

    private fun talk(fontScale: Float, width: Int) {
        MadeLife(app.features.health.store).whole()
        app.features.health.store.notifyChanged()
        open(height = 14_000, fontScale = fontScale, width = width)
        go(Route.AskChat)
        type("O que você quer dizer", "como tenho dormido?")
        tap("Conferir antes de enviar")
        assertTrue(texts().toString(), await { "Isto sai do celular agora" in texts() })
        assertEquals("nothing leaves before the tap", 0, sent.size)
        type("Chave de API do Claude", "sk-test-0123456789")
        tap("Enviar ao Claude")
        assertTrue(texts().toString(), await { "O Claude pediu isto ao app. Confira o que volta para ele." in texts() })
        assertEquals("the app's answer waits to be seen", 1, sent.size)
        val shown = texts().first { it.startsWith("Perguntei: quanto dormi essa semana?") }.replace('\u00a0', ' ')
        assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
        type("Chave de API do Claude", "sk-test-0123456789")
        tap("Enviar ao Claude")
        assertTrue(texts().toString(), await { "Você dormiu menos que o seu normal." in texts() })
        val result = sent[1].getJSONArray("messages").getJSONObject(2).getJSONArray("content").getJSONObject(0)
        assertEquals("t1", result.getString("tool_use_id"))
        assertEquals("what was shown is what went", shown, result.getString("content").replace('\u00a0', ' '))
        assertTrue(texts().toString(), texts().any { it.startsWith("Gasto nesta conversa") })
        assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
    }

    @Test
    fun `Claude asks the app, and each thing is seen before it leaves`() = talk(1f, 384)

    @Test
    fun `the conversation is whole with the largest text on a narrow screen`() = talk(2f, 320)

    @Test
    fun `after three things asked in a row it has to answer`() {
        ClaudeChat.post = { _, request ->
            sent += request
            replied("tool_use", block("tool_use", "id" to "t${sent.size}", "name" to ClaudeChat.TOOL, "input" to JSONObject().put("pergunta", "quantos passos dei hoje?")))
        }
        open(height = 14_000)
        go(Route.AskChat)
        type("O que você quer dizer", "como ando?")
        tap("Conferir antes de enviar")
        repeat(4) { i ->
            assertTrue(await { "Enviar ao Claude" in texts() })
            type("Chave de API do Claude", "sk-test-0123456789")
            tap("Enviar ao Claude")
            assertTrue(await { sent.size == i + 1 })
        }
        assertEquals(listOf(false, false, false, true), sent.map { it.has("tool_choice") })
    }

    @Test
    fun `a stopped question stays on the page and is marked as not going along`() {
        open(height = 14_000)
        go(Route.AskChat)
        type("O que você quer dizer", "como tenho dormido?")
        tap("Conferir antes de enviar")
        type("Chave de API do Claude", "sk-test-0123456789")
        tap("Enviar ao Claude")
        assertTrue(await { "Não enviar" in texts() && sent.size == 1 && "Enviar ao Claude" in texts() })
        tap("Não enviar")
        assertTrue(await { "Não vai mais junto: você parou esta pergunta" in texts() })
        type("O que você quer dizer", "e o meu peso?")
        tap("Conferir antes de enviar")
        type("Chave de API do Claude", "sk-test-0123456789")
        tap("Enviar ao Claude")
        assertTrue(await { sent.size == 2 })
        assertEquals(1, sent[1].getJSONArray("messages").length())
    }
}
