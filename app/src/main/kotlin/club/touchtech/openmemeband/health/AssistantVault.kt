package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.KeyVault
import org.json.JSONArray
import org.json.JSONObject

/** Optional device-local credentials and a record of what was authorized for external processing. */
internal class AssistantVault(context: Context) {
    data class Credential(val model: String, val key: String)
    enum class Disclosure { QUESTION_ONLY, SLEEP_RELATIVE_TIMES, SLEEP_WITH_DATES }
    data class Entry(val at: Long, val provider: SleepAssistantProvider, val model: String, val disclosure: Disclosure)

    private val prefs = context.applicationContext.getSharedPreferences("assistant_vault", Context.MODE_PRIVATE)

    fun load(provider: SleepAssistantProvider): Credential? {
        val sealed = prefs.getString(provider.name, null) ?: return null
        return runCatching {
            val json = JSONObject(KeyVault.open(sealed) ?: return null)
            val credential = Credential(json.getString("model"), json.getString("key"))
            credential.takeIf { SleepAssistant.valid(it.key, it.model) }
        }.getOrNull()
    }

    fun save(provider: SleepAssistantProvider, model: String, key: String) {
        require(SleepAssistant.valid(key, model))
        val protected = KeyVault.seal(JSONObject().put("model", model).put("key", key).toString())
        prefs.edit().putString(provider.name, protected).apply()
    }

    fun forget(provider: SleepAssistantProvider) {
        prefs.edit().remove(provider.name).apply()
    }

    fun history(): List<Entry> {
        val raw = prefs.getString("request_history", null) ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (index in 0 until minOf(array.length(), MAX_ENTRIES)) {
                val json = array.optJSONObject(index) ?: continue
                val provider = SleepAssistantProvider.entries.firstOrNull { it.name == json.optString("provider") } ?: continue
                val disclosure = Disclosure.entries.firstOrNull { it.name == json.optString("disclosure") } ?: continue
                add(Entry(json.optLong("at"), provider, json.optString("model"), disclosure))
            }
        }
    }

    fun record(provider: SleepAssistantProvider, model: String, disclosure: Disclosure) = synchronized(historyLock) {
        val array = JSONArray()
        val entries = (listOf(Entry(System.currentTimeMillis(), provider, model, disclosure)) + history()).take(MAX_ENTRIES)
        for (entry in entries) {
            array.put(JSONObject()
                .put("at", entry.at)
                .put("provider", entry.provider.name)
                .put("model", entry.model)
                .put("disclosure", entry.disclosure.name))
        }
        prefs.edit().putString("request_history", array.toString()).apply()
    }

    fun clearHistory() = synchronized(historyLock) {
        prefs.edit().remove("request_history").apply()
    }

    private companion object {
        const val MAX_ENTRIES = 30
        val historyLock = Any()
    }
}
