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

    /** What makes a day no usual one. */
    internal val ATYPICAL_KEYS = setOf(
        Factor.TRAVEL.key,
        Factor.ILLNESS.key,
        Factor.SHIFT_WORK.key,
        Factor.ATYPICAL.key,
    )

    data class Entry(
        /** Null when the person didn't answer: a grade nobody gave would weigh on every comparison. */
        val quality: Int? = null,
        val energy: Int? = null,
        val factors: Set<String> = emptySet(),
        val note: String = "",
        val updatedAt: Long = System.currentTimeMillis(),
    ) {
        val isEmpty: Boolean get() = quality == null && energy == null && factors.isEmpty() && note.isBlank()
    }

    fun Entry.isAtypicalContext(): Boolean = factors.any { it in ATYPICAL_KEYS }

    private val file = JsonFile("sleep_diary.json")
    val changes: StateFlow<Long> = file.changes

    fun get(context: Context, epochDay: Long): Entry? = all(context)[epochDay]

    private val entries = file.kept { root ->
        buildMap {
            for (key in root.keys()) {
                val day = key.toLongOrNull() ?: continue
                put(day, entry(root, day) ?: continue)
            }
        }
    }

    fun all(context: Context): Map<Long, Entry> {
        adoptQuickNotes(context)
        return entries(context)
    }

    private fun entry(root: JSONObject, day: Long): Entry? {
        val obj = root.optJSONObject(day.toString()) ?: return null
        val arr = obj.optJSONArray("factors") ?: JSONArray()
        return Entry(
            quality = obj.intOrNull("quality")?.coerceIn(1, 5),
            energy = obj.intOrNull("energy")?.coerceIn(1, 5),
            factors = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet(),
            note = obj.optString("note", ""),
            updatedAt = obj.optLong("updatedAt", 0L),
        )
    }

    /** An entry with no answer left in it is no entry. */
    private fun put(root: JSONObject, day: Long, entry: Entry) {
        if (entry.isEmpty) {
            root.remove(day.toString())
            return
        }
        root.put(
            day.toString(),
            JSONObject()
                .putOpt("quality", entry.quality?.coerceIn(1, 5))
                .putOpt("energy", entry.energy?.coerceIn(1, 5))
                .put("factors", JSONArray(entry.factors.sorted()))
                .put("note", entry.note.trim().take(280))
                .put("updatedAt", System.currentTimeMillis()),
        )
    }

    /** Changes one answer of a morning and leaves the others as they are. */
    fun update(context: Context, epochDay: Long, change: (Entry) -> Entry) {
        adoptQuickNotes(context)
        file.edit(context) { root -> put(root, epochDay, change(entry(root, epochDay) ?: Entry())) }
    }

    /**
     * The quick answers on the Sleep screen used to be kept apart from this diary, so a night marked unusual there
     * still counted here. They are moved in once, and again after an old backup is restored. The diary's own answers win.
     */
    private fun adoptQuickNotes(context: Context) {
        val notes = context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE)
        val old = notes.all.filterKeys { it.startsWith(ATYPICAL) || it.startsWith(QUALITY) || it.startsWith(TAGS) }
        fun words(value: Any?) = (value as? Set<*>)?.filterIsInstance<String>().orEmpty()
        val moved = old.filter { (key, value) -> !key.startsWith(TAGS) || words(value).any { it.trim().lowercase() in QUICK_TAGS } }
        if (moved.isEmpty()) return
        file.edit(context) { root ->
            moved.entries.groupBy { it.key.substringAfterLast('_').toLongOrNull() }.forEach { (day, answers) ->
                if (day == null) return@forEach
                var entry = entry(root, day) ?: Entry()
                answers.forEach { (key, value) ->
                    entry = when {
                        key.startsWith(ATYPICAL) -> if (value == true) entry.copy(factors = entry.factors + Factor.ATYPICAL.key) else entry
                        key.startsWith(QUALITY) -> entry.copy(quality = entry.quality ?: QUICK_QUALITY[value])
                        else -> entry.copy(factors = entry.factors + words(value).mapNotNull { QUICK_TAGS[it.trim().lowercase()]?.key })
                    }
                }
                put(root, day, entry)
            }
        }
        notes.edit().apply {
            moved.forEach { (key, value) ->
                val own = if (key.startsWith(TAGS)) words(value).filter { it.trim().lowercase() !in QUICK_TAGS }.toSet() else emptySet()
                if (own.isEmpty()) remove(key) else putStringSet(key, own)
            }
        }.commit()
    }

    private const val ATYPICAL = "atypical_"
    private const val QUALITY = "quality_"
    private const val TAGS = "tags_"
    private val QUICK_QUALITY = mapOf("POOR" to 2, "FAIR" to 3, "GOOD" to 4)

    /** The tags the quick card offered, which it saved as words in the phone's language. */
    private val QUICK_TAGS = mapOf(
        "late caffeine" to Factor.CAFFEINE, "cafeína tarde" to Factor.CAFFEINE,
        "evening workout" to Factor.LATE_WORKOUT, "treino à noite" to Factor.LATE_WORKOUT,
        "travel" to Factor.TRAVEL, "viagem" to Factor.TRAVEL,
        "shift change" to Factor.SHIFT_WORK, "mudança de turno" to Factor.SHIFT_WORK,
    )

    fun save(context: Context, epochDay: Long, entry: Entry) = update(context, epochDay) { entry }

    fun delete(context: Context, epochDay: Long) {
        if (get(context, epochDay) != null) file.edit(context) { it.remove(epochDay.toString()) }
    }

    private fun days(context: Context, fromEpochDay: Long, toEpochDay: Long) = all(context).keys.filter { it in fromEpochDay..toEpochDay }

    /** How many entries [deleteRange] would delete. */
    fun countRange(context: Context, fromEpochDay: Long, toEpochDay: Long): Int = days(context, fromEpochDay, toEpochDay).size

    fun deleteRange(context: Context, fromEpochDay: Long, toEpochDay: Long): Int {
        val gone = days(context, fromEpochDay, toEpochDay)
        if (gone.isNotEmpty()) file.edit(context) { root -> gone.forEach { root.remove(it.toString()) } }
        return gone.size
    }
}
