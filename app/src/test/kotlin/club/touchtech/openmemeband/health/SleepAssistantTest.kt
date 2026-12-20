package club.touchtech.openmemeband.health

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
}
