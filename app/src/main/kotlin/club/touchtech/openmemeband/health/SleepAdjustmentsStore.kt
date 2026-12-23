package club.touchtech.openmemeband.health

import android.content.Context
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Reversible manual start/end adjustments for sleep sessions (`files/sleep_adjustments.json`).
 * The original record from the band in `HealthStore` is never modified.
 */
internal object SleepAdjustmentsStore {
    data class Adjustment(
        val start: Long,
        val end: Long,
        val updatedAt: Long = System.currentTimeMillis(),
    )

    private val file = JsonFile("sleep_adjustments.json")
    private const val MIN_DURATION_SECONDS = 15 * 60L
    val changes: StateFlow<Long> = file.changes

    /**
     * The adjustment for the session [start]–[end]: the one made on the same start, else one whose times fill most of it.
     * The band can send a night again with another start, and the correction still belongs to it.
     */
    fun find(context: Context, start: Long, end: Long): Adjustment? = entry(context, start, end)?.value

    private fun entry(context: Context, start: Long, end: Long): Map.Entry<Long, Adjustment>? {
        val all = all(context).entries
        fun shared(a: Adjustment) = minOf(a.end, end) - maxOf(a.start, start)
        return all.firstOrNull { it.key == start }
            ?: all.filter { (_, a) -> shared(a) * 2 >= maxOf(a.end - a.start, end - start) }.maxByOrNull { shared(it.value) }
    }

    fun count(context: Context): Int = all(context).size

    fun save(context: Context, sessionStart: Long, sessionEnd: Long, adjustedStart: Long, adjustedEnd: Long): Boolean {
        if (adjustedEnd - adjustedStart < MIN_DURATION_SECONDS) return false
        remove(context, sessionStart, sessionEnd)
        file.edit(context) { root ->
            root.put(
                sessionStart.toString(),
                JSONObject()
                    .put("start", adjustedStart)
                    .put("end", adjustedEnd)
                    .put("updatedAt", System.currentTimeMillis()),
            )
        }
        return true
    }

    fun remove(context: Context, sessionStart: Long, sessionEnd: Long) {
        val key = entry(context, sessionStart, sessionEnd)?.key ?: return
        file.edit(context) { it.remove(key.toString()) }
    }

    private fun all(context: Context): Map<Long, Adjustment> {
        val root = file.read(context)
        val out = linkedMapOf<Long, Adjustment>()
        root.keys().forEach { key ->
            val sessionStart = key.toLongOrNull() ?: return@forEach
            val obj = root.optJSONObject(key) ?: return@forEach
            val start = obj.optLong("start", 0L)
            val end = obj.optLong("end", 0L)
            if (end - start >= MIN_DURATION_SECONDS) {
                out[sessionStart] = Adjustment(start, end, obj.optLong("updatedAt", 0L))
            }
        }
        return out
    }
}
