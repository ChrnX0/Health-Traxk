package club.touchtech.openmemeband.health

import android.content.Context
import kotlinx.coroutines.flow.StateFlow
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

    private val file = JsonFile("sleep_diary.json")
    val changes: StateFlow<Long> = file.changes

    fun get(context: Context, epochDay: Long): Entry? = all(context)[epochDay]

    fun all(context: Context): Map<Long, Entry> {
        val root = file.read(context)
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
        return out
    }

    fun save(context: Context, epochDay: Long, entry: Entry) = file.edit(context) { root ->
        root.put(
            epochDay.toString(),
            JSONObject()
                .put("quality", entry.quality.coerceIn(1, 5))
                .put("energy", entry.energy.coerceIn(1, 5))
                .put("factors", JSONArray(entry.factors.sorted()))
                .put("note", entry.note.trim().take(280))
                .put("updatedAt", System.currentTimeMillis()),
        )
    }

    fun delete(context: Context, epochDay: Long) {
        if (get(context, epochDay) != null) file.edit(context) { it.remove(epochDay.toString()) }
    }

    fun deleteRange(context: Context, fromEpochDay: Long, toEpochDay: Long): Int {
        val gone = all(context).keys.filter { it in fromEpochDay..toEpochDay }
        if (gone.isNotEmpty()) file.edit(context) { root -> gone.forEach { root.remove(it.toString()) } }
        return gone.size
    }
}
