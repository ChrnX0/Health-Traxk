package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.Guidance
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class SleepAssistantProvider(val label: String, val defaultModel: String, val usesSleepReport: Boolean = true) {
    CLAUDE("Claude", "claude-sonnet-4-6"),
    GEMINI("Gemini", "gemini-2.5-flash"),
    GROK("Grok", "grok-4"),
    OPENAI("OpenAI", "gpt-4.1-mini"),
    PERPLEXITY("Perplexity", "sonar", usesSleepReport = false),
}

internal class SleepAssistantHttpError(val status: Int) : IOException("Assistant HTTP $status")

internal object SleepAssistant {
    private val modelId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}")
    private val keyFormat = Regex("[!-~]{8,512}")
    private const val INSTRUCTIONS =
        "Responda em português do Brasil. Analise somente os dados fornecidos. Diferencie medições " +
            "e estimativas, interprete null como ausência de dado e não trate a duração da sessão " +
            "como tempo dormido. Informe limitações. Não diagnostique ou prescreva tratamentos."

    /** How to say it (043); what may be said doesn't change. */
    internal fun style(tone: Guidance.Tone): String = when (tone) {
        Guidance.Tone.NEUTRAL -> ""
        Guidance.Tone.SHORT -> " Responda em no máximo cinco frases."
        Guidance.Tone.ENCOURAGING -> " Use um tom encorajador, sem omitir problemas nem limitações."
        Guidance.Tone.DETAILED -> " Explique em detalhe, citando os números usados em cada conclusão."
    }

    fun valid(providerKey: String, model: String): Boolean = keyFormat.matches(providerKey) && modelId.matches(model)

    suspend fun ask(provider: SleepAssistantProvider, key: String, model: String, question: String, report: String?, tone: Guidance.Tone = Guidance.Tone.NEUTRAL): String =
        withContext(Dispatchers.IO) {
            require(valid(key, model) && question.isNotBlank() && question.length <= 2_000)
            val prompt = if (provider.usesSleepReport) {
                "Pergunta: $question\n\nSessão de sono (JSON):\n${requireNotNull(report)}"
            } else question
            val instructions = INSTRUCTIONS + style(tone)
            val endpoint = when (provider) {
                SleepAssistantProvider.CLAUDE -> "https://api.anthropic.com/v1/messages"
                SleepAssistantProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                SleepAssistantProvider.GROK -> "https://api.x.ai/v1/chat/completions"
                SleepAssistantProvider.OPENAI -> "https://api.openai.com/v1/responses"
                SleepAssistantProvider.PERPLEXITY -> "https://api.perplexity.ai/chat/completions"
            }
            val request = when (provider) {
                SleepAssistantProvider.CLAUDE -> JSONObject()
                    .put("model", model)
                    .put("max_tokens", 1000)
                    .put("system", instructions)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                SleepAssistantProvider.GEMINI -> JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", textParts(instructions)))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", textParts(prompt))))
                    .put("generationConfig", JSONObject().put("maxOutputTokens", 2000))
                SleepAssistantProvider.OPENAI -> JSONObject()
                    .put("model", model)
                    .put("store", false)
                    .put("max_output_tokens", 1800)
                    .put("instructions", instructions)
                    .put("input", prompt)
                SleepAssistantProvider.GROK, SleepAssistantProvider.PERPLEXITY -> JSONObject()
                    .put("model", model)
                    .put("max_tokens", 1000)
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", if (provider.usesSleepReport) instructions
                            else "Responda em português do Brasil, cite fontes e informe limitações. Não diagnostique nem prescreva tratamentos.${style(tone)}"))
                        .put(JSONObject().put("role", "user").put("content", prompt)))
            }
            val connection = URL(endpoint).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.connectTimeout = 15_000
                connection.readTimeout = 45_000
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
                if (provider == SleepAssistantProvider.GROK || provider == SleepAssistantProvider.PERPLEXITY) {
                    val answer = response.optJSONArray("choices")?.optJSONObject(0)
                        ?.optJSONObject("message")?.optString("content")?.takeIf(String::isNotBlank)
                        ?: throw IOException("Empty assistant response")
                    if (provider != SleepAssistantProvider.PERPLEXITY) return@withContext answer
                    val citations = response.optJSONArray("citations")
                    val results = response.optJSONArray("search_results")
                    val sources = buildList {
                        for (index in 0 until minOf(citations?.length() ?: results?.length() ?: 0, 12)) {
                            val url = citations?.optString(index) ?: results?.optJSONObject(index)?.optString("url")
                            if (url != null && url.startsWith("https://")) add("[${index + 1}] $url")
                        }
                    }
                    return@withContext if (sources.isEmpty()) answer else "$answer\n\nFontes:\n${sources.joinToString("\n")}"
                }
                if (provider == SleepAssistantProvider.OPENAI) {
                    val output = response.optJSONArray("output") ?: throw IOException("Empty assistant response")
                    val text = buildList {
                        for (i in 0 until output.length()) {
                            val message = output.optJSONObject(i) ?: continue
                            if (message.optString("type") != "message") continue
                            val parts = message.optJSONArray("content") ?: continue
                            for (j in 0 until parts.length()) {
                                val part = parts.optJSONObject(j) ?: continue
                                if (part.optString("type") == "output_text") add(part.getString("text"))
                            }
                        }
                    }.joinToString("\n\n")
                    return@withContext text.takeIf(String::isNotBlank) ?: throw IOException("Empty assistant response")
                }
                val parts = when (provider) {
                    SleepAssistantProvider.CLAUDE -> response.optJSONArray("content")
                    SleepAssistantProvider.GEMINI -> response.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                    SleepAssistantProvider.GROK, SleepAssistantProvider.OPENAI, SleepAssistantProvider.PERPLEXITY -> null
                }
                val answer = parts?.let {
                    (0 until it.length()).mapNotNull { i ->
                        it.optJSONObject(i)?.takeUnless { part -> part.optBoolean("thought") }
                            ?.optString("text")?.takeIf(String::isNotBlank)
                    }.joinToString("\n\n")
                }
                answer?.takeIf(String::isNotBlank) ?: throw IOException("Empty assistant response")
            } finally {
                connection.disconnect()
            }
        }

    private fun textParts(text: String): JSONArray = JSONArray().put(JSONObject().put("text", text))
}
