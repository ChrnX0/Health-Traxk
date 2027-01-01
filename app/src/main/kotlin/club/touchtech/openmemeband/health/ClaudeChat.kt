package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.AssistantCostEstimate
import org.json.JSONArray
import org.json.JSONObject

/** A question that Claude asked the app, to be answered under the same [id]. */
internal data class ChatLookup(val id: String, val question: String)

/** What Claude sent back. [content] is kept as it came: the next request has to carry it unchanged. */
internal class ChatReply(val content: JSONArray, val text: String, val lookups: List<ChatLookup>, val stop: String, val costUsd: Double)

/** A conversation in which Claude has one tool: asking the app about the history. The app does every sum. */
internal object ClaudeChat {
    const val TOOL = "consultar_historico"

    /** Thinking counts here too. */
    const val MAX_TOKENS = 6_000

    /** How many times in a row Claude may ask the app before it has to answer. */
    const val MAX_ROUNDS = 3

    /** What one conversation may cost, at the most. */
    const val CAP_USD = 0.50

    /** Replaced by the tests, which have no network and no key. */
    var post: suspend (key: String, request: JSONObject) -> JSONObject = SleepAssistant::claude

    /** [lookUp] false once Claude has asked as often as it may: then it has to answer with what it has. */
    fun request(model: String, instructions: String, tool: String, argument: String, messages: JSONArray, lookUp: Boolean): JSONObject = JSONObject()
        .put("model", model)
        .put("max_tokens", MAX_TOKENS)
        .put("system", instructions)
        .put(
            "tools",
            JSONArray().put(
                JSONObject().put("name", TOOL).put("description", tool).put(
                    "input_schema",
                    JSONObject().put("type", "object")
                        .put("properties", JSONObject().put("pergunta", JSONObject().put("type", "string").put("description", argument)))
                        .put("required", JSONArray().put("pergunta")),
                ),
            ),
        )
        .put("messages", messages)
        .apply { if (!lookUp) put("tool_choice", JSONObject().put("type", "none")) }

    fun said(text: String): JSONObject = JSONObject().put("role", "user").put("content", text)

    fun heard(reply: ChatReply): JSONObject = JSONObject().put("role", "assistant").put("content", reply.content)

    /** The app's answers, each under the id that Claude asked with. */
    fun results(answers: List<Pair<ChatLookup, String>>): JSONObject = JSONObject().put("role", "user").put(
        "content",
        JSONArray().apply { answers.forEach { (lookup, text) -> put(JSONObject().put("type", "tool_result").put("tool_use_id", lookup.id).put("content", text)) } },
    )

    fun reply(model: String, response: JSONObject): ChatReply {
        val content = response.optJSONArray("content") ?: JSONArray()
        val parts = (0 until content.length()).mapNotNull(content::optJSONObject)
        val usage = response.optJSONObject("usage")
        val rate = AssistantCostEstimate.rateFor(model)
        val cost = if (rate == null || usage == null) 0.0 else
            (usage.optLong("input_tokens") * rate.inputPerMillionUsd + usage.optLong("output_tokens") * rate.outputPerMillionUsd) / 1_000_000
        return ChatReply(
            content,
            parts.filter { it.optString("type") == "text" }.joinToString("\n\n") { it.optString("text") }.trim(),
            parts.filter { it.optString("type") == "tool_use" && it.optString("name") == TOOL }
                .map { ChatLookup(it.getString("id"), it.optJSONObject("input")?.optString("pergunta").orEmpty().take(300)) },
            response.optString("stop_reason"),
            cost,
        )
    }

    /** What the API adds of its own where tools are offered, with room to spare. */
    private const val OVERHEAD_TOKENS = 1_000

    /**
     * The most that sending [request] can cost, or null for a model whose price isn't known. No token is shorter than a byte, so counting every byte as one can
     * only tell more than what will be paid, never less.
     */
    fun atMost(model: String, request: JSONObject): Double? = AssistantCostEstimate.rateFor(model)?.let { rate ->
        ((request.toString().encodeToByteArray().size + OVERHEAD_TOKENS) * rate.inputPerMillionUsd + MAX_TOKENS * rate.outputPerMillionUsd) / 1_000_000
    }
}
