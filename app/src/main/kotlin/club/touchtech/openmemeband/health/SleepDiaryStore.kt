package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local 10-second morning sleep diary keyed by wake-up epoch day (`LocalDate.toEpochDay()`).
 * Stored separately from raw band data (`files/sleep_diary.json`) and included in app backups.
 */
internal object SleepDiaryStore {
    enum class Factor(val key: String) {
        CAFFEINE("caffeine"),
        LATE_WORKOUT("late_workout"),
        STRESS("stress"),
        SCREEN("screen"),
        TRAVEL("travel"),
        ILLNESS("illness"),
        SHIFT_WORK("shift_work"),
        ATYPICAL("atypical"),
        ALCOHOL("alcohol"),
        NOISE("noise"),
        NAP("nap"),
    }

    private val ATYPICAL_KEYS = setOf(
        Factor.TRAVEL.key,
        Factor.ILLNESS.key,
        Factor.SHIFT_WORK.key,
        Factor.ATYPICAL.key,
    )

    data class Entry(
        val quality: Int,
        val energy: Int,
        val factors: Set<String> = emptySet(),
        val note: String = "",
        val updatedAt: Long = System.currentTimeMillis(),
    )

    fun Entry.isAtypicalContext(): Boolean = factors.any { it in ATYPICAL_KEYS }

    private const val FILE_NAME = "sleep_diary.json"
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun get(context: Context, epochDay: Long): Entry? = loadAll(context)[epochDay]

    @Synchronized
    fun all(context: Context): Map<Long, Entry> = loadAll(context)

    @Synchronized
    fun save(context: Context, epochDay: Long, entry: Entry) {
        val all = loadAll(context).toMutableMap()
        all[epochDay] = entry.copy(
            quality = entry.quality.coerceIn(1, 5),
            energy = entry.energy.coerceIn(1, 5),
            note = entry.note.trim().take(280),
            updatedAt = System.currentTimeMillis(),
        )
        writeAll(context, all)
    }

    @Synchronized
    fun delete(context: Context, epochDay: Long) {
        val all = loadAll(context).toMutableMap()
        if (all.remove(epochDay) != null) writeAll(context, all)
    }

    @Synchronized
    fun deleteRange(context: Context, fromEpochDay: Long, toEpochDay: Long): Int {
        val all = loadAll(context)
        val kept = all.filterKeys { it !in fromEpochDay..toEpochDay }
        val removed = all.size - kept.size
        if (removed > 0) writeAll(context, kept)
        return removed
    }

    private fun loadAll(context: Context): Map<Long, Entry> {
        val target = file(context)
        if (!target.isFile) return emptyMap()
        return runCatching {
            val root = JSONObject(target.readText())
            val out = linkedMapOf<Long, Entry>()
            root.keys().forEach { key ->
                val day = key.toLongOrNull() ?: return@forEach
                val obj = root.optJSONObject(key) ?: return@forEach
                val arr = obj.optJSONArray("factors") ?: JSONArray()
                val factors = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
                out[day] = Entry(
                    quality = obj.optInt("quality", 3).coerceIn(1, 5),
                    energy = obj.optInt("energy", 3).coerceIn(1, 5),
                    factors = factors,
                    note = obj.optString("note", ""),
                    updatedAt = obj.optLong("updatedAt", 0L),
                )
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun writeAll(context: Context, entries: Map<Long, Entry>) {
        val root = JSONObject()
        entries.forEach { (day, entry) ->
            root.put(
                day.toString(),
                JSONObject()
                    .put("quality", entry.quality)
                    .put("energy", entry.energy)
                    .put("factors", JSONArray(entry.factors.sorted()))
                    .put("note", entry.note)
                    .put("updatedAt", entry.updatedAt),
            )
        }
        val target = file(context)
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(root.toString(2))
        tmp.renameTo(target)
        _changes.value = System.currentTimeMillis()
    }
}
