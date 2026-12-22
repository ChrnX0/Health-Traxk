package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import org.json.JSONArray
import org.json.JSONObject

/**
 * Files what the user noted in the Traxk band app: moods in [WellbeingStore], sets in [StrengthLogStore].
 * The band repeats a note until we confirm it, so the ids already filed are remembered
 * (`files/traxk_band.json`): something deleted here doesn't come back because a confirmation got lost.
 */
internal object TraxkNotes {
    private val file = JsonFile("traxk_band.json")

    /**
     * Files the new ones among [notes] and returns every id the band can forget: also notes this version
     * can't read, which would otherwise be sent for ever. Call off the main thread, one message at a time.
     */
    fun take(context: Context, notes: JSONArray, now: Long = System.currentTimeMillis() / 1000): List<String> {
        val saved = file.read(context)
        val seen = saved.optJSONArray("seen").strings()
        val known = seen.toHashSet()
        val shifts = shifts(context, saved, notes, now)
        val answered = mutableListOf<String>()
        for (i in 0 until notes.length()) {
            val note = notes.optJSONObject(i) ?: continue
            val id = note.optString("i").takeIf { it.isNotEmpty() && it.length <= MAX_ID } ?: continue
            // A failed write throws, and the band keeps the note.
            if (known.add(id)) file(context, note, now, shifts)
            answered += id
        }
        val fresh = answered.distinct() - seen.toSet()
        if (fresh.isNotEmpty()) file.edit(context) { it.put("seen", JSONArray((seen + fresh).takeLast(REMEMBERED))) }
        return answered
    }

    /**
     * For each workout noted while the band's clock was wrong, by the start it says: the seconds that put its
     * sets in the right time, keeping the pauses between them. The last wrong set is taken to be from just
     * before the first right one, or from now. Remembered, because the rest of the workout may come later.
     */
    private fun shifts(context: Context, saved: JSONObject, notes: JSONArray, now: Long): Map<String, Long> {
        val old = saved.optJSONObject("shifts") ?: JSONObject()
        val all = LinkedHashMap<String, Long>()
        old.keys().forEach { all[it] = old.optLong(it) }
        val workouts = (0 until notes.length()).mapNotNull { notes.optJSONObject(it) }
            .filter { it.optString("k") == "set" && it.longOrNull("st") != null && it.longOrNull("at") != null }
            .groupBy({ it.getLong("st") }, { it.getLong("at") })
        val before = all.size
        for ((start, times) in workouts) {
            val (right, wrong) = times.partition { possible(it, now) }
            if (start.toString() in all || (wrong.isEmpty() && possible(start, now))) continue
            all[start.toString()] = (right.minOrNull()?.minus(1) ?: now) - (wrong.maxOrNull() ?: start)
        }
        if (all.size > before) {
            val kept = all.entries.toList().takeLast(REMEMBERED_SHIFTS)
            file.edit(context) { root -> root.put("shifts", JSONObject().also { o -> kept.forEach { (start, by) -> o.put(start, by) } }) }
        }
        return all
    }

    private fun possible(time: Long, now: Long) = time in EARLIEST..now + CLOCK_SLACK_S

    private fun file(context: Context, note: JSONObject, now: Long, shifts: Map<String, Long>) {
        val at = note.longOrNull("at")?.takeIf { possible(it, now) }
        val shift = shifts[note.optString("st")] ?: 0
        fun righted(time: Long) = if (possible(time, now)) time else time + shift
        when (note.optString("k")) {
            "mood" -> {
                val level = note.intOrNull("v")?.takeIf { it in 1..5 } ?: return
                val mood = note.optString("m").ifEmpty { return }.take(MAX_ID)
                // A band whose clock was reset still said how the user feels; the time it got here is the best guess.
                WellbeingStore.save(context, Wellbeing.Mood(mood, at ?: now, level))
            }
            "set" -> {
                val start = righted(note.longOrNull("st") ?: return)
                val time = righted(note.longOrNull("at") ?: return)
                val reps = note.intOrNull("r")?.takeIf { it in 1..200 } ?: return
                val name = note.optString("x").trim().take(MAX_NAME).ifEmpty { return }
                val kg = if (note.has("w")) note.optDouble("w").takeIf { it.isFinite() && it > 0 && it <= 1000 } else null
                if (!possible(time, now) || start !in EARLIEST..time) return
                StrengthLogStore.change(context, start) { s ->
                    if (s.exercises.any { e -> e.sets.any { it.at == time } }) s else StrengthLog.add(s, name, StrengthLog.Entry(reps, kg, time))
                }
            }
            "undo" -> {
                val start = righted(note.longOrNull("st") ?: return)
                StrengthLogStore.change(context, start) { StrengthLog.removeAt(it, righted(note.optLong("at"))) }
            }
        }
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    private const val MAX_ID = 40
    /** Longer names aren't offered on the band, so they can't come back cut. */
    const val MAX_NAME = 120
    private const val REMEMBERED = 500
    private const val REMEMBERED_SHIFTS = 20
    private const val CLOCK_SLACK_S = 10 * 60L

    /** 2025: before the Band 10 existed. */
    private const val EARLIEST = 1_735_689_600L
}
