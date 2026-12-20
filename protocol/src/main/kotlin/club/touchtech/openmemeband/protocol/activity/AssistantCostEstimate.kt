package club.touchtech.openmemeband.protocol.activity

/**
 * Rough local cost estimate (USD) for an outgoing AI query based on approximate character length
 * (~4 chars/token) and a static per-1M-token reference rate table. Always labeled as an estimate.
 * Idea 048: Pre-send cost estimate.
 */
public object AssistantCostEstimate {
    public data class Rate(val inputPerMillionUsd: Double, val outputPerMillionUsd: Double)

    public data class Estimate(
        val inputTokens: Int,
        val maxOutputTokens: Int,
        val estimatedUsd: Double,
    )

    public fun rateFor(modelId: String): Rate? {
        val m = modelId.lowercase()
        return when {
            m.startsWith("claude-sonnet") -> Rate(3.0, 15.0)
            m.startsWith("claude-opus") -> Rate(15.0, 75.0)
            m.startsWith("claude-haiku") -> Rate(0.8, 4.0)
            m.startsWith("gemini-2.5-flash") -> Rate(0.3, 2.5)
            m.startsWith("gemini-2.5-pro") -> Rate(1.25, 10.0)
            m.startsWith("gpt-4.1-mini") -> Rate(0.4, 1.6)
            m.startsWith("gpt-4.1") -> Rate(2.0, 8.0)
            m.startsWith("grok-4") -> Rate(3.0, 15.0)
            m.startsWith("sonar") -> Rate(1.0, 1.0)
            else -> null
        }
    }

    public fun estimate(modelId: String, promptChars: Int, maxOutputTokens: Int = 1000): Estimate? {
        val rate = rateFor(modelId) ?: return null
        val inputTokens = ((promptChars.coerceAtLeast(0) + 3) / 4).coerceAtLeast(1)
        val cost = (inputTokens * rate.inputPerMillionUsd + maxOutputTokens.coerceAtLeast(0) * rate.outputPerMillionUsd) / 1_000_000.0
        return Estimate(inputTokens, maxOutputTokens.coerceAtLeast(0), cost)
    }
}
