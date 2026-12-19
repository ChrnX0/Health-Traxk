package club.touchtech.openmemeband.health

import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class SleepAssistantProvider(val label: String, val defaultModel: String) {
    CLAUDE("Claude", "claude-sonnet-4-6"),
    GEMINI("Gemini", "gemini-2.5-flash"),
    GROK("Grok", "grok-4"),
}

internal class SleepAssistantHttpError(val status: Int) : IOException("Assistant HTTP $status")

internal object SleepAssistant {
    private val modelId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}")
    private val keyFormat = Regex("[!-~]{8,512}")
    private const val INSTRUCTIONS =
        "Responda em português do Brasil. Analise somente os dados fornecidos. Diferencie medições " +
            "e estimativas, interprete null como ausência de dado e não trate a duração da sessão " +
            "como tempo dormido. Informe limitações. Não diagnostique ou prescreva tratamentos."

    fun valid(providerKey: String, model: String): Boolean = keyFormat.matches(providerKey) && modelId.matches(model)

    suspend fun ask(provider: SleepAssistantProvider, key: String, model: String, question: String, report: String): String =
        withContext(Dispatchers.IO) {
            require(valid(key, model) && question.isNotBlank() && question.length <= 2_000)
            val prompt = "Pergunta: $question\n\nSessão de sono (JSON):\n$report"
            val endpoint = when (provider) {
                SleepAssistantProvider.CLAUDE -> "https://api.anthropic.com/v1/messages"
                SleepAssistantProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                SleepAssistantProvider.GROK -> "https://api.x.ai/v1/chat/completions"
            }
            val request = when (provider) {
                SleepAssistantProvider.CLAUDE -> JSONObject()
                    .put("model", model)
                    .put("max_tokens", 1000)
                    .put("system", INSTRUCTIONS)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                SleepAssistantProvider.GEMINI -> JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", textParts(INSTRUCTIONS)))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", textParts(prompt))))
                    .put("generationConfig", JSONObject().put("maxOutputTokens", 2000))
                SleepAssistantProvider.GROK -> JSONObject()
                    .put("model", model)
                    .put("max_tokens", 1000)
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", INSTRUCTIONS))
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
                    SleepAssistantProvider.GROK -> connection.setRequestProperty("Authorization", "Bearer $key")
                }
                connection.outputStream.use { it.write(request.toString().encodeToByteArray()) }
                val status = connection.responseCode
                if (status !in 200..299) throw SleepAssistantHttpError(status)
                val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                if (provider == SleepAssistantProvider.GROK) {
                    return@withContext response.optJSONArray("choices")?.optJSONObject(0)
                        ?.optJSONObject("message")?.optString("content")?.takeIf(String::isNotBlank)
                        ?: throw IOException("Empty assistant response")
                }
                val parts = when (provider) {
                    SleepAssistantProvider.CLAUDE -> response.optJSONArray("content")
                    SleepAssistantProvider.GEMINI -> response.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                    SleepAssistantProvider.GROK -> null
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
