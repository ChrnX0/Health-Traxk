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

    fun get(context: Context, sessionStart: Long): Adjustment? = all(context)[sessionStart]

    fun count(context: Context): Int = all(context).size

    fun save(context: Context, sessionStart: Long, adjustedStart: Long, adjustedEnd: Long): Boolean {
        if (adjustedEnd - adjustedStart < MIN_DURATION_SECONDS) return false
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

    fun remove(context: Context, sessionStart: Long) {
        if (get(context, sessionStart) != null) file.edit(context) { it.remove(sessionStart.toString()) }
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
