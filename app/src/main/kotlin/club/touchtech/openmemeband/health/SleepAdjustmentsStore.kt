package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.data.Span
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * The start and end the user gave a sleep, in `files/sleep_adjustments.json` (in backups). [HealthStore.sleeps] applies
 * them; the rows from the band are never changed, so taking a correction away brings the original back.
 */
internal object SleepAdjustmentsStore {
    /** [recordedEnd] is when the record ended as the user saw it; null in a correction made before that was kept. */
    data class Adjustment(
        val start: Long,
        val end: Long,
        val updatedAt: Long = System.currentTimeMillis(),
        val recordedEnd: Long? = null,
    )

    private val file = JsonFile("sleep_adjustments.json")
    private const val MIN_DURATION_SECONDS = 15 * 60L

    /** The band can end the same night a few minutes apart in two files. Past this, it is telling more, or less, of it. */
    private const val SAME_END_SECONDS = 15 * 60L
    val changes: StateFlow<Long> = file.changes

    private class Read(val folder: String, val version: Long, val all: Map<Long, Adjustment>)

    /** The parsed corrections, kept until the file changes: every sleep query asks for them. */
    @Volatile private var cached: Read? = null

    /** What the user set, by the start of the sleep as it was recorded. */
    fun all(context: Context): Map<Long, Adjustment> {
        val folder = context.filesDir.path
        val version = file.changes.value
        cached?.takeIf { it.folder == folder && it.version == version }?.let { return it.all }
        val root = file.read(context)
        val out = linkedMapOf<Long, Adjustment>()
        root.keys().forEach { key ->
            val sessionStart = key.toLongOrNull() ?: return@forEach
            val obj = root.optJSONObject(key) ?: return@forEach
            val start = obj.optLong("start", 0L)
            val end = obj.optLong("end", 0L)
            if (end - start >= MIN_DURATION_SECONDS) {
                out[sessionStart] = Adjustment(start, end, obj.optLong("updatedAt", 0L), obj.longOrNull("recordedEnd"))
            }
        }
        cached = Read(folder, version, out)
        return out
    }

    /** The times of those of [sleeps], as recorded, that the user corrected in [all], by their recorded start. */
    fun timesOf(sleeps: List<HealthStore.Sleep>, all: Map<Long, Adjustment>): Map<Long, Span> {
        val starts = sleeps.mapTo(HashSet()) { it.start }
        return buildMap {
            for (s in sleeps) {
                // Found by its times and not by its start, a correction may be another stretch's that is still there.
                val (on, to) = entry(all, s.start, s.end)?.takeIf { it.key == s.start || it.key !in starts } ?: continue
                times(on, to, Span(s.start, s.end))?.let { put(s.start, it) }
            }
        }
    }

    /**
     * The correction for the session [start]–[end]: the one made on the same start, else one made on a sleep that shares
     * half of its time and half of this one's. The band can send a night again with another start, and it still belongs to it.
     */
    private fun entry(all: Map<Long, Adjustment>, start: Long, end: Long): Map.Entry<Long, Adjustment>? {
        fun shared(e: Map.Entry<Long, Adjustment>): Long {
            val made = if (e.value.recordedEnd == null) Span(e.value.start, e.value.end) else Span(e.key, e.value.recordedEnd!!)
            val shared = minOf(made.end, end) - maxOf(made.start, start)
            return if (shared * 2 >= maxOf(made.end - made.start, end - start)) shared else 0
        }
        return all.entries.firstOrNull { it.key == start } ?: all.entries.filter { shared(it) > 0 }.maxByOrNull(::shared)
    }

    /**
     * What [to], made on the sleep recorded from [on], says of that sleep as the band has it [now]. A time the user left
     * alone follows the band, and so does the end of a night that went on after it was corrected. Null if nothing changes.
     */
    private fun times(on: Long, to: Adjustment, now: Span): Span? {
        val later = now.end - (to.recordedEnd ?: now.end)
        val start = if (to.start == on) now.start else to.start
        val end = when {
            to.end == to.recordedEnd || later > SAME_END_SECONDS -> now.end
            later < -SAME_END_SECONDS -> minOf(to.end, now.end)
            else -> to.end
        }
        return Span(start, end).takeIf { it != now && end - start >= MIN_DURATION_SECONDS }
    }

    fun count(context: Context): Int = all(context).size

    /** Gives the sleep recorded at [sessionStart]–[sessionEnd] other times; its own take the correction away. */
    fun save(context: Context, sessionStart: Long, sessionEnd: Long, adjustedStart: Long, adjustedEnd: Long): Boolean {
        val back = adjustedStart == sessionStart && adjustedEnd == sessionEnd
        if (!back && adjustedEnd - adjustedStart < MIN_DURATION_SECONDS) return false
        val old = entry(all(context), sessionStart, sessionEnd)?.key
        // One write: whoever follows [changes] must not find the night without the old correction and before the new one.
        file.edit(context) { root ->
            old?.let { root.remove(it.toString()) }
            if (!back) root.put(
                sessionStart.toString(),
                JSONObject()
                    .put("start", adjustedStart)
                    .put("end", adjustedEnd)
                    .put("updatedAt", System.currentTimeMillis())
                    .put("recordedEnd", sessionEnd),
            )
        }
        return true
    }

    /** Tests delete the file between runs. */
    internal fun forgetCache() {
        cached = null
    }
}
