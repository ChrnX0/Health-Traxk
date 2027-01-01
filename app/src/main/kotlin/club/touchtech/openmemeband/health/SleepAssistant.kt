package club.touchtech.openmemeband.health

import android.content.res.Resources
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.Guidance
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** [retired] were offered first once; whoever kept one of them gets today's instead. Checked on 2026-12-23. */
internal enum class SleepAssistantProvider(
    val label: String,
    val defaultModel: String,
    val retired: Set<String>,
    val usesSleepReport: Boolean = true,
) {
    CLAUDE("Claude", "claude-sonnet-5-6", setOf("claude-sonnet-4-6")),
    GEMINI("Gemini", "gemini-3.8-flash", setOf("gemini-2.5-flash")),
    GROK("Grok", "grok-4.7", setOf("grok-4")),
    OPENAI("OpenAI", "gpt-6-luna", setOf("gpt-4.1-mini")),
    PERPLEXITY("Perplexity", "perplexity/sonar", setOf("sonar"), usesSleepReport = false);

    /** The model to ask when [model] is what was kept from last time. */
    fun current(model: String): String = if (model.isBlank() || model in retired) defaultModel else model
}

/** What the assistant is told besides the question, and what the app adds to its answer. It answers in the language that it is told in: the app's. */
internal data class AssistantWording(
    val instructions: String,
    /** For who looks on the web and gets no measurement. */
    val searchInstructions: String,
    val question: String,
    val data: String,
    val sources: String,
) {
    companion object {
        fun of(resources: Resources, tone: Guidance.Tone): AssistantWording {
            // How to say it (043); what may be said doesn't change.
            val manner = when (tone) {
                Guidance.Tone.NEUTRAL -> null
                Guidance.Tone.SHORT -> R.string.traxk_ai_told_short
                Guidance.Tone.ENCOURAGING -> R.string.traxk_ai_told_encouraging
                Guidance.Tone.DETAILED -> R.string.traxk_ai_told_detailed
            }
            fun told(what: Int) = listOfNotNull(what, manner).joinToString(" ") { resources.getString(it) }
            return AssistantWording(
                told(R.string.traxk_ai_told),
                told(R.string.traxk_ai_told_search),
                resources.getString(R.string.traxk_ai_told_question),
                resources.getString(R.string.traxk_ai_told_data),
                resources.getString(R.string.traxk_ai_sources),
            )
        }
    }
}

internal class SleepAssistantHttpError(val status: Int) : IOException("Assistant HTTP $status")

internal object SleepAssistant {
    private val modelId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,49}(/[a-zA-Z0-9][a-zA-Z0-9._-]{0,49})?")
    private val keyFormat = Regex("[!-~]{8,512}")
    /** Today's models think before they answer, and that counts here too: with less, the answer comes cut or empty. */
    const val MAX_TOKENS = 6_000
    private const val MAX_SOURCES = 12

    fun valid(providerKey: String, model: String): Boolean = keyFormat.matches(providerKey) && modelId.matches(model)

    suspend fun ask(provider: SleepAssistantProvider, key: String, model: String, question: String, report: String?, wording: AssistantWording, shape: JSONObject? = null): String =
        withContext(Dispatchers.IO) {
            require(valid(key, model) && question.isNotBlank() && question.length <= 2_000)
            val prompt = if (provider.usesSleepReport) {
                "${wording.question} $question\n\n${wording.data}\n${requireNotNull(report)}"
            } else question
            val request = request(provider, model, prompt, wording, shape)
            val connection = URL(endpoint(provider, model)).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.connectTimeout = 15_000
                connection.readTimeout = 120_000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                when (provider) {
                    SleepAssistantProvider.CLAUDE -> {
                        connection.setRequestProperty("x-api-key", key)
                        connection.setRequestProperty("anthropic-version", "2023-06-01")
                    }
                    SleepAssistantProvider.GEMINI -> connection.setRequestProperty("x-goog-api-key", key)
                    SleepAssistantProvider.GROK, SleepAssistantProvider.OPENAI, SleepAssistantProvider.PERPLEXITY ->
                        connection.setRequestProperty("Authorization", "Bearer $key")
                }
                connection.outputStream.use { it.write(request.toString().encodeToByteArray()) }
                val status = connection.responseCode
                if (status !in 200..299) throw SleepAssistantHttpError(status)
                val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                answer(provider, response, wording)
            } finally {
                connection.disconnect()
            }
        }

    /** One turn of a conversation with Claude: [request] goes as it is, and its answer comes back whole. */
    suspend fun claude(key: String, request: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        require(valid(key, request.getString("model")))
        val connection = URL(endpoint(SleepAssistantProvider.CLAUDE, "")).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 120_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-api-key", key)
            connection.setRequestProperty("anthropic-version", "2023-06-01")
            connection.outputStream.use { it.write(request.toString().encodeToByteArray()) }
            val status = connection.responseCode
            if (status !in 200..299) throw SleepAssistantHttpError(status)
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    internal fun endpoint(provider: SleepAssistantProvider, model: String): String = when (provider) {
        SleepAssistantProvider.CLAUDE -> "https://api.anthropic.com/v1/messages"
        SleepAssistantProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        SleepAssistantProvider.GROK -> "https://api.x.ai/v1/chat/completions"
        SleepAssistantProvider.OPENAI -> "https://api.openai.com/v1/responses"
        SleepAssistantProvider.PERPLEXITY -> "https://api.perplexity.ai/v1/agent"
    }

    internal fun request(provider: SleepAssistantProvider, model: String, prompt: String, wording: AssistantWording, shape: JSONObject? = null): JSONObject {
        val instructions = wording.instructions
        return when (provider) {
            SleepAssistantProvider.CLAUDE -> JSONObject()
                .put("model", model)
                .put("max_tokens", MAX_TOKENS)
                .put("system", instructions)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                // The answer in a given form, where one is asked for: only Claude is asked that way.
                .apply { shape?.let { put("output_config", JSONObject().put("format", JSONObject().put("type", "json_schema").put("schema", it))) } }
            SleepAssistantProvider.GEMINI -> JSONObject()
                .put("systemInstruction", JSONObject().put("parts", textParts(instructions)))
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", textParts(prompt))))
                .put("generationConfig", JSONObject().put("maxOutputTokens", MAX_TOKENS))
            SleepAssistantProvider.OPENAI -> JSONObject()
                .put("model", model)
                .put("store", false)
                .put("max_output_tokens", MAX_TOKENS)
                .put("instructions", instructions)
                .put("input", prompt)
            SleepAssistantProvider.GROK -> JSONObject()
                .put("model", model)
                .put("max_completion_tokens", MAX_TOKENS)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", instructions))
                    .put(JSONObject().put("role", "user").put("content", prompt)))
            SleepAssistantProvider.PERPLEXITY -> JSONObject()
                .put("model", model)
                .put("max_output_tokens", MAX_TOKENS)
                .put("instructions", wording.searchInstructions)
                .put("input", prompt)
                .put("tools", JSONArray().put(JSONObject().put("type", "web_search")))
        }
    }

    /** The text of a provider's [response]; an answer without any is an error. */
    internal fun answer(provider: SleepAssistantProvider, response: JSONObject, wording: AssistantWording): String {
        val text = when (provider) {
            SleepAssistantProvider.CLAUDE -> partsText(response.optJSONArray("content"))
            SleepAssistantProvider.GEMINI ->
                partsText(response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts"))
            SleepAssistantProvider.GROK ->
                response.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            SleepAssistantProvider.OPENAI, SleepAssistantProvider.PERPLEXITY ->
                response.optJSONArray("output").objects().filter { it.optString("type") == "message" }
                    .joinToString("\n\n") { message -> partsText(message.optJSONArray("content")) }
        }
        if (text.isBlank()) throw IOException("Empty assistant response")
        val sources = if (provider == SleepAssistantProvider.PERPLEXITY) sources(response) else emptyList()
        return if (sources.isEmpty()) text else "$text\n\n${wording.sources}\n${sources.joinToString("\n")}"
    }

    /** Numbered as the answer cites them, so one that can't be shown leaves its number out. */
    private fun sources(response: JSONObject): List<String> =
        response.optJSONArray("output").objects().filter { it.optString("type") == "search_results" }
            .flatMap { it.optJSONArray("results").objects() }.take(MAX_SOURCES)
            .mapIndexedNotNull { i, result -> result.optString("url").takeIf { it.startsWith("https://") }?.let { "[${i + 1}] $it" } }

    /** What a list of parts says, without the model's thinking. */
    private fun partsText(parts: JSONArray?): String =
        parts.objects().filterNot { it.optBoolean("thought") }.mapNotNull { it.optString("text").takeIf(String::isNotBlank) }.joinToString("\n\n")

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

    private fun textParts(text: String): JSONArray = JSONArray().put(JSONObject().put("text", text))
}
