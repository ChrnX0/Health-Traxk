package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.Judged
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * All that the daily summary sent, word for word, and what came back, so that the user can see it after. In `files/daily_summary.json`, on
 * this phone only: it is not in backups.
 */
internal object DailySummaryStore {
    /** [items] are the numbered things that were [sent]; [kept] is null where no answer could be read. [costUsd] is the most that it may have cost. */
    data class Sent(
        val day: Long, val at: Long, val model: String, val sent: String, val items: List<Pair<HealthArea?, String>>,
        val kept: Judged.Kept? = null, val status: Int? = null, val costUsd: Double = 0.0,
    )

    private const val MAX_ENTRIES = 60

    private val file = JsonFile("daily_summary.json")
    val changes: StateFlow<Long> = file.changes

    /** The newest first. */
    val all: (Context) -> List<Sent> = file.kept(::entries)

    private fun entries(root: JSONObject): List<Sent> = root.objects(JsonFile.LIST) { o ->
        Sent(
            o.getLong("day"), o.getLong("at"), o.getString("model"), o.getString("sent"),
            o.objects("items") { i -> (if (i.has("area")) HealthArea.valueOf(i.getString("area")) else null) to i.getString("text") },
            if (!o.has("messages")) null else Judged.Kept(
                o.objects("messages") { m -> Judged.Message(m.getInt("item"), m.getString("text"), m.getString("why"), m.getString("tip")) },
                o.optInt("refused"),
            ),
            o.intOrNull("status"), o.optDouble("cost", 0.0),
        )
    }

    /** Puts [sent] first, in place of the one of the same sending. */
    fun put(context: Context, sent: Sent) = save(context) { all -> (listOf(sent) + all.filterNot { it.at == sent.at }).take(MAX_ENTRIES) }

    /** What came back of one already listed. One erased while the answer was on its way stays erased. */
    fun answered(context: Context, sent: Sent) = save(context) { all -> all.map { if (it.at == sent.at) sent else it } }

    /** For one that never left the phone. */
    fun remove(context: Context, at: Long) = save(context) { all -> all.filterNot { it.at == at } }

    fun prune(context: Context, oldest: Long) {
        if (all(context).any { it.at < oldest }) save(context) { all -> all.filter { it.at >= oldest } }
    }

    fun clear(context: Context) = file.delete(context)

    private fun save(context: Context, change: (List<Sent>) -> List<Sent>) = file.edit(context) { root ->
        root.put(JsonFile.LIST, JSONArray(change(entries(root)).map { e ->
            JSONObject().put("day", e.day).put("at", e.at).put("model", e.model).put("sent", e.sent).put("cost", e.costUsd).putOpt("status", e.status)
                .put("items", JSONArray(e.items.map { (area, text) -> JSONObject().putOpt("area", area?.name).put("text", text) }))
                .apply {
                    e.kept?.let { kept ->
                        put("refused", kept.refused)
                        put("messages", JSONArray(kept.messages.map { JSONObject().put("item", it.item).put("text", it.text).put("why", it.why).put("tip", it.tip) }))
                    }
                }
        }))
    }
}
