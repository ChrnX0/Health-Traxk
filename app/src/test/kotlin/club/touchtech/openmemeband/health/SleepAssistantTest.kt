package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.AssistantCostEstimate
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SleepAssistantTest {
    @Test
    fun `valid accepts typical keys and model names`() {
        assertTrue(SleepAssistant.valid("sk-ant-api03-1234567890", "claude-sonnet-4-6"))
        assertTrue(SleepAssistant.valid("AIzaSyD12345678", "gemini-2.5-flash"))
        assertTrue(SleepAssistant.valid("xai-1234567890", "grok-4"))
        assertTrue(SleepAssistant.valid("sk-proj-1234567890", "gpt-4.1-mini"))
    }

    @Test
    fun `valid rejects short keys or whitespace or bad model ids`() {
        assertFalse(SleepAssistant.valid("short", "claude-sonnet-4-6"))
        assertFalse(SleepAssistant.valid("sk-key with space", "claude-sonnet-4-6"))
        assertFalse(SleepAssistant.valid("sk-valid-key-123", "../etc/passwd"))
        assertFalse(SleepAssistant.valid("sk-valid-key-123", ""))
    }

    @Test
    fun `perplexity does not receive sleep report`() {
        assertFalse(SleepAssistantProvider.PERPLEXITY.usesSleepReport)
        assertTrue(SleepAssistantProvider.CLAUDE.usesSleepReport)
        assertTrue(SleepAssistantProvider.GEMINI.usesSleepReport)
        assertTrue(SleepAssistantProvider.GROK.usesSleepReport)
        assertTrue(SleepAssistantProvider.OPENAI.usesSleepReport)
    }

    private val wording = AssistantWording("Analise os dados.", "Cite fontes.", "Pergunta:", "Dados:", "Fontes:")
    private fun request(provider: SleepAssistantProvider) = SleepAssistant.request(provider, provider.defaultModel, "Pergunta", wording)

    @Test
    fun `every model offered first is a valid one`() {
        SleepAssistantProvider.entries.forEach { assertTrue(SleepAssistant.valid("sk-proj-1234567890", it.defaultModel), it.defaultModel) }
    }

    @Test
    fun `no model that was or is about to be switched off is offered first`() {
        val gone = SleepAssistantProvider.entries.flatMap { it.retired }
        assertTrue(gone.containsAll(listOf("claude-sonnet-4-6", "gemini-2.5-flash", "grok-4", "gpt-4.1-mini", "sonar")), "$gone")
        SleepAssistantProvider.entries.forEach { assertFalse(it.defaultModel in gone, it.defaultModel) }
    }

    /** One that searches the web as often as it likes has none: what that costs is known only afterwards. */
    @Test
    fun `what is offered first says what it may cost`() {
        val silent = SleepAssistantProvider.entries.filter { AssistantCostEstimate.estimate(it.defaultModel, 4_000, SleepAssistant.MAX_TOKENS) == null }
        assertEquals(listOf(SleepAssistantProvider.PERPLEXITY), silent)
    }

    @Test
    fun `an old choice moves on and one typed by hand stays`() {
        assertEquals(SleepAssistantProvider.GEMINI.defaultModel, SleepAssistantProvider.GEMINI.current("gemini-2.5-flash"))
        assertEquals(SleepAssistantProvider.GEMINI.defaultModel, SleepAssistantProvider.GEMINI.current(""))
        assertEquals("gemini-3.8-pro", SleepAssistantProvider.GEMINI.current("gemini-3.8-pro"))
    }

    @Test
    fun `models that think first have room left for the answer`() {
        assertTrue(request(SleepAssistantProvider.CLAUDE).getInt("max_tokens") >= 4_000)
        assertTrue(request(SleepAssistantProvider.GEMINI).getJSONObject("generationConfig").getInt("maxOutputTokens") >= 4_000)
        assertTrue(request(SleepAssistantProvider.OPENAI).getInt("max_output_tokens") >= 4_000)
        assertTrue(request(SleepAssistantProvider.GROK).getInt("max_completion_tokens") >= 4_000)
        assertFalse(request(SleepAssistantProvider.GROK).has("max_tokens"))
    }

    @Test
    fun `perplexity is asked through its agent address, with a web search`() {
        assertEquals("https://api.perplexity.ai/v1/agent", SleepAssistant.endpoint(SleepAssistantProvider.PERPLEXITY, "perplexity/sonar"))
        val request = request(SleepAssistantProvider.PERPLEXITY)
        assertEquals("Pergunta", request.getString("input"))
        assertEquals("Cite fontes.", request.getString("instructions"))
        assertEquals("web_search", request.getJSONArray("tools").getJSONObject(0).getString("type"))
    }

    @Test
    fun `perplexity's answer comes with its sources`() {
        val response = JSONObject(
            """{"output":[
              {"type":"search_results","results":[{"url":"https://a.example/1"},{"url":"http://not-safe.example"},{"url":"https://b.example/2"}]},
              {"type":"message","content":[{"type":"output_text","text":"Resposta."}]}]}""",
        )
        assertEquals("Resposta.\n\nFontes:\n[1] https://a.example/1\n[3] https://b.example/2", SleepAssistant.answer(SleepAssistantProvider.PERPLEXITY, response, wording))
    }

    @Test
    fun `thinking is not part of the answer`() {
        val claude = JSONObject("""{"content":[{"type":"thinking","thinking":""},{"type":"text","text":"Oi"}]}""")
        assertEquals("Oi", SleepAssistant.answer(SleepAssistantProvider.CLAUDE, claude, wording))
        val gemini = JSONObject("""{"candidates":[{"content":{"parts":[{"thought":true,"text":"hmm"},{"text":"Oi"}]}}]}""")
        assertEquals("Oi", SleepAssistant.answer(SleepAssistantProvider.GEMINI, gemini, wording))
    }
}
