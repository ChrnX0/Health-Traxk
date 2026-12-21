package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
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

    private const val FILE_NAME = "assistant_log.json"
    private const val MAX_ENTRIES = 100

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun list(context: Context): List<Entry> {
        val target = file(context)
        if (!target.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(target.readText())
            (0 until arr.length()).mapNotNull { index ->
                val obj = arr.optJSONObject(index) ?: return@mapNotNull null
                Entry(
                    timestampMillis = obj.optLong("ts", 0L),
                    provider = obj.optString("provider", ""),
                    model = obj.optString("model", ""),
                    includedDates = obj.optBoolean("includedDates", false),
                    category = obj.optString("category", ""),
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun record(
        context: Context,
        provider: SleepAssistantProvider,
        model: String,
        includedDates: Boolean,
        comparison: Boolean = false,
    ) {
        val entry = Entry(
            timestampMillis = System.currentTimeMillis(),
            provider = provider.label,
            model = model,
            includedDates = includedDates && provider.usesSleepReport,
            category = when {
                !provider.usesSleepReport -> CATEGORY_QUESTION
                comparison -> CATEGORY_COMPARISON
                else -> CATEGORY_SLEEP
            },
        )
        val updated = (listOf(entry) + list(context)).take(MAX_ENTRIES)
        write(context, updated)
    }

    @Synchronized
    fun prune(context: Context, oldest: Long) {
        val all = list(context)
        val kept = all.filter { it.timestampMillis >= oldest }
        if (kept.size < all.size) write(context, kept)
    }

    @Synchronized
    fun clear(context: Context) {
        val target = file(context)
        if (target.exists()) target.delete()
    }

    private fun write(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject()
                    .put("ts", entry.timestampMillis)
                    .put("provider", entry.provider)
                    .put("model", entry.model)
                    .put("includedDates", entry.includedDates)
                    .put("category", entry.category),
            )
        }
        val target = file(context)
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(arr.toString(2))
        tmp.renameTo(target)
    }
}
