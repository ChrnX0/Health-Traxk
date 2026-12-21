package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private const val FILE_NAME = "sleep_adjustments.json"
    private const val MIN_DURATION_SECONDS = 15 * 60L
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun get(context: Context, sessionStart: Long): Adjustment? = loadAll(context)[sessionStart]

    fun count(context: Context): Int = synchronized(this) { loadAll(context).size }

    @Synchronized
    fun save(context: Context, sessionStart: Long, adjustedStart: Long, adjustedEnd: Long): Boolean {
        if (adjustedEnd - adjustedStart < MIN_DURATION_SECONDS) return false
        val all = loadAll(context).toMutableMap()
        all[sessionStart] = Adjustment(adjustedStart, adjustedEnd, System.currentTimeMillis())
        writeAll(context, all)
        return true
    }

    @Synchronized
    fun remove(context: Context, sessionStart: Long) {
        val all = loadAll(context).toMutableMap()
        if (all.remove(sessionStart) != null) writeAll(context, all)
    }

    private fun loadAll(context: Context): Map<Long, Adjustment> {
        val target = file(context)
        if (!target.isFile) return emptyMap()
        return runCatching {
            val root = JSONObject(target.readText())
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
            out
        }.getOrDefault(emptyMap())
    }

    private fun writeAll(context: Context, entries: Map<Long, Adjustment>) {
        val root = JSONObject()
        entries.forEach { (sessionStart, adj) ->
            root.put(
                sessionStart.toString(),
                JSONObject()
                    .put("start", adj.start)
                    .put("end", adj.end)
                    .put("updatedAt", adj.updatedAt),
            )
        }
        val target = file(context)
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(root.toString(2))
        tmp.renameTo(target)
        _changes.value = System.currentTimeMillis()
    }
}
