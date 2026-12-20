package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssistantCostEstimateTest {
    @Test
    fun `estimates cost for known models`() {
        val est = AssistantCostEstimate.estimate("gemini-2.5-flash", promptChars = 4000, maxOutputTokens = 1000)
        assertNotNull(est)
        assertTrue(est.inputTokens == 1000)
        assertTrue(est.estimatedUsd > 0.0 && est.estimatedUsd < 0.01)
    }

    @Test
    fun `returns null for unknown custom model`() {
        assertNull(AssistantCostEstimate.estimate("custom-local-llm", promptChars = 1000))
    }
}
