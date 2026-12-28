package club.touchtech.openmemeband.protocol.activity

import kotlin.math.ceil

/**
 * The most that a question to an assistant may cost, in dollars, told before it is sent (idea 048): what is sent, counted by its letters, and the longest answer
 * that the request allows. Always labelled as an estimate.
 */
public object AssistantCostEstimate {
    public data class Rate(val inputPerMillionUsd: Double, val outputPerMillionUsd: Double)

    public data class Estimate(
        val inputTokens: Int,
        val maxOutputTokens: Int,
        val estimatedUsd: Double,
    )

    /** Data is mostly figures and marks, of which few go into one token. */
    private const val LETTERS_IN_A_TOKEN = 2.5

    /**
     * By the pages of those who offer them, on 2026-12-28; Gemini 3.8 Flash as from the first day of 2027. One that isn't here has no estimate, which is better than the
     * price of another. So has one that looks things up on the web: how many times it will, and pay for, nobody knows before.
     */
    private val rates = mapOf(
        "claude-fable-5-2" to Rate(8.0, 40.0),
        "claude-fable-5-1" to Rate(10.0, 50.0),
        "claude-fable-5" to Rate(10.0, 50.0),
        "claude-opus-5-6" to Rate(4.0, 20.0),
        "claude-opus-5-5" to Rate(4.0, 20.0),
        "claude-opus-5" to Rate(5.0, 25.0),
        "claude-sonnet-5-6" to Rate(2.0, 10.0),
        "claude-sonnet-5-5" to Rate(2.0, 10.0),
        "claude-sonnet-5" to Rate(2.0, 10.0),
        "claude-sonnet-4-6" to Rate(3.0, 15.0),
        "claude-haiku-5-5" to Rate(0.1, 0.5),
        "claude-haiku-4-5" to Rate(1.0, 5.0),
        "gemini-4-carbon" to Rate(4.0, 20.0),
        "gemini-4-neon" to Rate(3.0, 15.0),
        "gemini-4-hydrogen" to Rate(1.5, 7.5),
        "gemini-3.8-flash" to Rate(1.5, 7.5),
        "gemini-3.1-pro-preview" to Rate(2.0, 12.0),
        "gemini-3.5-flash-lite" to Rate(0.3, 2.5),
        "gpt-6.3-astra" to Rate(8.0, 40.0),
        "gpt-6.2-astra" to Rate(8.0, 40.0),
        "gpt-6-astra" to Rate(10.0, 50.0),
        "gpt-6.2-sol" to Rate(2.0, 10.0),
        "gpt-6.1-sol" to Rate(2.0, 10.0),
        "gpt-6-sol" to Rate(2.0, 10.0),
        "gpt-6.1-terra" to Rate(1.0, 5.0),
        "gpt-6-luna" to Rate(0.1, 0.5),
        "gpt-5.6-sol" to Rate(5.0, 30.0),
        "gpt-5.6-terra" to Rate(2.0, 12.0),
        "gpt-5.6-luna" to Rate(0.2, 1.2),
        "grok-4.7" to Rate(2.0, 6.0),
        "grok-4.6" to Rate(2.0, 6.0),
        "grok-4.5" to Rate(2.0, 6.0),
        "grok-4.3" to Rate(1.25, 2.5),
    )

    /** A name may end with the day of its version. */
    private val day = Regex("-\\d{4}-?\\d{2}-?\\d{2}$")

    public fun rateFor(modelId: String): Rate? = rates[modelId.lowercase().replace(day, "")]

    public fun estimate(modelId: String, promptChars: Int, maxOutputTokens: Int): Estimate? {
        val rate = rateFor(modelId) ?: return null
        val inputTokens = ceil(promptChars.coerceAtLeast(0) / LETTERS_IN_A_TOKEN).toInt().coerceAtLeast(1)
        val cost = (inputTokens * rate.inputPerMillionUsd + maxOutputTokens.coerceAtLeast(0) * rate.outputPerMillionUsd) / 1_000_000.0
        return Estimate(inputTokens, maxOutputTokens.coerceAtLeast(0), cost)
    }
}
