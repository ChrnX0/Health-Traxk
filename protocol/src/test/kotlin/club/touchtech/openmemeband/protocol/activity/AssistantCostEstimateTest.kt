package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.AssistantCostEstimate.Rate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AssistantCostEstimateTest {
    /** 4,000 letters of data are 1,600 tokens, at two dollars a million, and 6,000 tokens of an answer are at ten. */
    @Test
    fun `it counts what is sent and the longest answer`() {
        val told = assertNotNull(AssistantCostEstimate.estimate("claude-sonnet-5-6", promptChars = 4000, maxOutputTokens = 6000))
        assertEquals(1600, told.inputTokens)
        assertEquals(6000, told.maxOutputTokens)
        assertEquals(0.0632, told.estimatedUsd, 1e-9)
        assertEquals(1, assertNotNull(AssistantCostEstimate.estimate("grok-4.7", promptChars = 0, maxOutputTokens = 0)).inputTokens)
    }

    @Test
    fun `a model has the price of its own version`() {
        assertEquals(Rate(3.0, 15.0), AssistantCostEstimate.rateFor("claude-sonnet-4-6"))
        assertEquals(Rate(2.0, 10.0), AssistantCostEstimate.rateFor("Claude-Sonnet-5-5"))
        assertEquals(Rate(4.0, 20.0), AssistantCostEstimate.rateFor("claude-opus-5-6-20261020"))
        assertEquals(Rate(0.1, 0.5), AssistantCostEstimate.rateFor("gpt-6-luna-2026-11-05"))
    }

    /** The price of the version before would be told as if somebody had looked. */
    @Test
    fun `a model that nobody knows the price of has no estimate`() {
        listOf("custom-local-llm", "claude-sonnet-7", "gemini-3.8-flash-image", "perplexity/sonar", "").forEach {
            assertNull(AssistantCostEstimate.estimate(it, promptChars = 1000, maxOutputTokens = 6000), it)
        }
    }
}
