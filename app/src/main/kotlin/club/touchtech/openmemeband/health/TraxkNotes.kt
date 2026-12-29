package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.intake.Intake
import club.touchtech.openmemeband.protocol.intake.IntakeKind
import org.json.JSONArray
import org.json.JSONObject

/**
 * Files what the user noted in the Traxk band app: moods in [WellbeingStore], sets in [StrengthLogStore],
 * coffee, drink, meal and medicine in [IntakeStore].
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
        val new = (0 until notes.length()).mapNotNull { notes.optJSONObject(it) }.filter { it.optString("i") !in known }
        val shifts = shifts(context, saved, new, now)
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
     * How a workout noted while the band's clock was wrong is put right: [by] seconds are added to its wrong
     * times, which keeps the pauses. [last] is the latest wrong time so far. A clock [ahead] was so since the
     * workout began; this is kept and not worked out again, as a time ahead looks right once it has passed.
     */
    private class Shift(val by: Long, val last: Long, val ahead: Boolean) {
        fun wrong(time: Long, start: Long) = if (ahead) time >= start else time < EARLIEST
        fun righted(time: Long, start: Long) = if (wrong(time, start)) time + by else time
    }

    /**
     * The corrections by the start each workout says. The last wrong set is taken to be from just before the
     * first right one after it, or from now. A long workout comes in several messages, so a later one can show
     * that its sets were from earlier than thought; what was already filed is then moved too.
     */
    private fun shifts(context: Context, saved: JSONObject, notes: List<JSONObject>, now: Long): Map<Long, Shift> {
        val old = saved.optJSONObject("shifts") ?: JSONObject()
        val all = LinkedHashMap<Long, Shift>()
        old.keys().forEach { key -> old.getJSONObject(key).let { all[key.toLong()] = Shift(it.getLong("by"), it.getLong("last"), it.getBoolean("ahead")) } }
        val workouts = notes.filter { it.optString("k") == "set" && it.longOrNull("st") != null && it.longOrNull("at") != null }
            .groupBy({ it.getLong("st") }, { it.getLong("at") })
        var changed = false
        for ((start, times) in workouts) {
            val before = all[start]
            if (before == null && possible(start, now) && times.all { possible(it, now) }) continue
            val guess = before ?: Shift(0, Long.MIN_VALUE, ahead = start >= EARLIEST && (times + start).any { it > now + CLOCK_SLACK_S })
            val lastWrong = times.indexOfLast { guess.wrong(it, start) }
            val last = maxOf(guess.last, times.filter { guess.wrong(it, start) }.maxOrNull() ?: Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE } ?: start
            val right = times.drop(lastWrong + 1).minOrNull()
            val by = (right?.minus(1) ?: now) - last
            // Messages take a while to get here, differently each time: that alone doesn't move a workout.
            val moves = before == null || by < before.by - (if (right == null) DELAY_S else 0)
            val after = Shift(if (moves) by else guess.by, last, guess.ahead)
            if (moves) {
                StrengthLogStore.shift(
                    context, guess.righted(start, start), after.righted(start, start), after.by - guess.by, all = before == null && guess.ahead, said = start,
                )
            }
            all[start] = after
            changed = true
        }
        if (changed) {
            val kept = all.entries.toList().takeLast(REMEMBERED_SHIFTS)
            file.edit(context) { root ->
                root.put("shifts", JSONObject().also { o -> kept.forEach { (start, s) -> o.put(start.toString(), JSONObject().put("by", s.by).put("last", s.last).put("ahead", s.ahead)) } })
            }
        }
        return all
    }

    private fun possible(time: Long, now: Long) = time in EARLIEST..now + CLOCK_SLACK_S

    private fun file(context: Context, note: JSONObject, now: Long, shifts: Map<Long, Shift>) {
        val at = note.longOrNull("at")?.takeIf { possible(it, now) }
        when (note.optString("k")) {
            "mood" -> {
                val level = note.intOrNull("v")?.takeIf { it in 1..5 } ?: return
                val mood = note.optString("m").ifEmpty { return }.take(MAX_ID)
                // A band whose clock was reset still said how the user feels; the time it got here is the best guess.
                WellbeingStore.save(context, Wellbeing.Mood(mood, at ?: now, level))
            }
            "set" -> {
                val said = StrengthLog.Said(note.longOrNull("st") ?: return, note.longOrNull("at") ?: return)
                val shift = shifts[said.start]
                val start = shift?.righted(said.start, said.start) ?: said.start
                val time = shift?.righted(said.at, said.start) ?: said.at
                val estimated = shift?.wrong(said.at, said.start) == true
                val reps = note.intOrNull("r")?.takeIf { it in 1..200 } ?: return
                val name = note.optString("x").trim().take(MAX_NAME).ifEmpty { return }
                val kg = if (note.has("w")) note.optDouble("w").takeIf { it.isFinite() && it > 0 && it <= 1000 } else null
                if (!possible(time, now) || start !in EARLIEST..time) return
                // By the wrist's clock, as far before the tap that noted it as it says: a clock put right moves both alike.
                val before = note.longOrNull("to")?.let { said.at - it }?.takeIf { it in 0..StrengthLog.MAX_REST_S }
                val set = StrengthLog.Entry(reps, kg, time, estimated, warmUp = note.optInt("u") == 1, wrist = true, said = said, stopped = before?.let { time - it })
                StrengthLogStore.change(context, { StrengthLog.ofWrist(it, start, time, estimated) }) { s ->
                    if (StrengthLog.ofWristAt(s, said, time) == null) StrengthLog.add(s, name, set) else s
                }
            }
            // Noted on the wrist. The same one sent again, or changed there, takes the place of what it was.
            "in" -> {
                val kind = IntakeKind.of(note.optString("w")) ?: return
                val ref = note.optString("m").ifEmpty { return }.take(MAX_ID)
                IntakeStore.put(context, Intake("wrist $ref".hashCode().toLong(), kind, at ?: now))
            }
            "undo" -> {
                val said = StrengthLog.Said(note.longOrNull("st") ?: return, note.longOrNull("at") ?: return)
                val shift = shifts[said.start]
                StrengthLogStore.change(context, shift?.righted(said.start, said.start) ?: said.start) {
                    StrengthLog.takeBack(it, said, shift?.righted(said.at, said.start) ?: said.at)
                }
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
    private const val DELAY_S = 60L

    /** 2025: before the Band 10 existed. */
    private const val EARLIEST = 1_735_689_600L
}
