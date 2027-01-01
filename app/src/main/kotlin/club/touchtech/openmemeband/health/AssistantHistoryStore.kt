package club.touchtech.openmemeband.health

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local audit log of outgoing AI assistant requests (`files/assistant_log.json`).
 * Records metadata only (timestamp, provider, model, date flag, category) — never API keys or prompt content.
 * Deliberately excluded from `AppBackup.PATHS`.
 */
internal object AssistantHistoryStore {
    data class Entry(
        val timestampMillis: Long,
        val provider: String,
        val model: String,
        val includedDates: Boolean,
        val category: String,
    )

    const val CATEGORY_SLEEP = "sleep_session"
    const val CATEGORY_QUESTION = "question_only"

    /** The same question and data sent to two providers for comparison (idea 053). */
    const val CATEGORY_COMPARISON = "sleep_comparison"

    /** What "Perguntar" answered, sent to be explained. */
    const val CATEGORY_HISTORY = "history_question"

    /** The day's portrait, sent for the AI to say what deserves attention. */
    const val CATEGORY_NOTES = "day_notes"

    /** The same portrait, sent once a day on its own. */
    const val CATEGORY_DAILY = "daily_summary"

    private const val MAX_ENTRIES = 100

    private val file = JsonFile("assistant_log.json")

    fun list(context: Context): List<Entry> = entries(file.read(context))

    private fun entries(root: JSONObject): List<Entry> = root.objects(JsonFile.LIST) { entry ->
        Entry(
            timestampMillis = entry.optLong("ts", 0L),
            provider = entry.optString("provider", ""),
            model = entry.optString("model", ""),
            includedDates = entry.optBoolean("includedDates", false),
            category = entry.optString("category", ""),
        )
    }

    fun record(
        context: Context,
        provider: SleepAssistantProvider,
        model: String,
        includedDates: Boolean,
        comparison: Boolean = false,
        category: String? = null,
    ) {
        val entry = Entry(
            timestampMillis = System.currentTimeMillis(),
            provider = provider.label,
            model = model,
            includedDates = includedDates && provider.usesSleepReport,
            category = category ?: when {
                !provider.usesSleepReport -> CATEGORY_QUESTION
                comparison -> CATEGORY_COMPARISON
                else -> CATEGORY_SLEEP
            },
        )
        change(context) { (listOf(entry) + it).take(MAX_ENTRIES) }
    }

    fun prune(context: Context, oldest: Long) {
        if (list(context).any { it.timestampMillis < oldest }) change(context) { all -> all.filter { it.timestampMillis >= oldest } }
    }

    fun clear(context: Context) = file.delete(context)

    private fun change(context: Context, change: (List<Entry>) -> List<Entry>) = file.edit(context) { root ->
        val entries = change(entries(root)).map { entry ->
            JSONObject()
                .put("ts", entry.timestampMillis)
                .put("provider", entry.provider)
                .put("model", entry.model)
                .put("includedDates", entry.includedDates)
                .put("category", entry.category)
        }
        root.put(JsonFile.LIST, JSONArray(entries))
    }
}
