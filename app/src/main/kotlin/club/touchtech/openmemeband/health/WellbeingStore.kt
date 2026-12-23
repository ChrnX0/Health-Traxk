package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Symptoms, moods, breathing sessions, tips being tried and goal pauses (`files/wellbeing.json`, in backups). */
internal object WellbeingStore {
    private const val SYMPTOMS = "symptoms"
    private const val BREATHING = "breathing"
    private const val TIPS = "tips"
    private const val PAUSES = "pauses"
    private const val MOODS = "moods"
    private val file = JsonFile("wellbeing.json")
    val changes: StateFlow<Long> = file.changes

    fun symptoms(context: Context): List<Wellbeing.Symptom> = file.read(context).objects(SYMPTOMS) { o ->
        Wellbeing.Symptom(
            o.getString("id"), o.getString("name"), o.getLong("start"), o.getInt("intensity").coerceIn(1, 5), o.intOrNull("minutes"), o.optString("note"),
        )
    }

    fun save(context: Context, s: Wellbeing.Symptom) = put(
        context, SYMPTOMS, s.id,
        JSONObject().put("name", s.name).put("start", s.start).put("intensity", s.intensity).putOpt("minutes", s.minutes).put("note", s.note),
    )

    fun breathing(context: Context): List<Wellbeing.Breathing> = file.read(context).objects(BREATHING) { o ->
        Wellbeing.Breathing(
            o.getLong("start"), o.getInt("seconds"), o.getString("pattern"),
            o.intOrNull("before"), o.intOrNull("after"), o.intOrNull("bpmBefore"), o.intOrNull("bpmAfter"),
        )
    }

    fun save(context: Context, b: Wellbeing.Breathing) = put(
        context, BREATHING, b.start.toString(),
        JSONObject().put("start", b.start).put("seconds", b.seconds).put("pattern", b.pattern)
            .putOpt("before", b.before).putOpt("after", b.after).putOpt("bpmBefore", b.bpmBefore).putOpt("bpmAfter", b.bpmAfter),
    )

    fun tips(context: Context): List<Wellbeing.Tip> = file.read(context).objects(TIPS) { o ->
        Wellbeing.Tip(
            o.getString("id"), o.getString("text"), o.getLong("since"), o.getLong("review"),
            o.optString("outcome").ifEmpty { null }?.let { Wellbeing.Outcome.valueOf(it) }, o.optString("note"),
        )
    }

    fun save(context: Context, t: Wellbeing.Tip) = put(
        context, TIPS, t.id,
        JSONObject().put("text", t.text).put("since", t.since).put("review", t.review).putOpt("outcome", t.outcome?.name).put("note", t.note),
    )

    fun pauses(context: Context): List<Wellbeing.Pause> = file.read(context).objects(PAUSES) { o ->
        Wellbeing.Pause(o.getString("id"), o.getLong("from"), o.getLong("to"), o.optString("reason"))
    }

    fun save(context: Context, p: Wellbeing.Pause) = put(context, PAUSES, p.id, JSONObject().put("from", p.from).put("to", p.to).put("reason", p.reason))

    fun moods(context: Context): List<Wellbeing.Mood> = file.read(context).objects(MOODS) { o ->
        Wellbeing.Mood(o.getString("id"), o.getLong("at"), o.getInt("level").coerceIn(1, 5))
    }

    fun save(context: Context, m: Wellbeing.Mood) = put(context, MOODS, m.id, JSONObject().put("at", m.at).put("level", m.level))

    fun deleteMood(context: Context, id: String) = remove(context, MOODS, id)
    fun deleteSymptom(context: Context, id: String) = remove(context, SYMPTOMS, id)
    fun deleteBreathing(context: Context, start: Long) = remove(context, BREATHING, start.toString())
    fun deleteTip(context: Context, id: String) = remove(context, TIPS, id)
    fun deletePause(context: Context, id: String) = remove(context, PAUSES, id)

    private fun put(context: Context, key: String, id: String, entry: JSONObject) = file.edit(context) { root ->
        root.put(key, JSONArray(root.others(key, id) + entry.put("id", id)))
    }

    private fun remove(context: Context, key: String, id: String) = file.edit(context) { it.put(key, JSONArray(it.others(key, id))) }

    /** Every other entry as it is in the file, also the ones this version can't read. */
    private fun JSONObject.others(key: String, id: String): List<JSONObject> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter { it.optString("id") != id }
    }
}

/** What the band recorded per epoch day, to set beside the days with a symptom. */
internal data class DailyMeasures(val sleepMin: Map<Long, Double>, val restingHr: Map<Long, Double>, val workoutMin: Map<Long, Double>) {
    companion object {
        fun read(store: HealthStore, from: LocalDate, to: LocalDate, zone: ZoneId): DailyMeasures {
            val start = from.atStartOfDay(zone).toEpochSecond()
            val end = to.plusDays(1).atStartOfDay(zone).toEpochSecond()
            fun day(ts: Long) = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate().toEpochDay()
            val days = from.toEpochDay()..to.toEpochDay()
            val sleep = store.sleeps(start - 86_400, end).filter { !it.nap }
                .mapNotNull { s -> s.recordedSleepMinutes?.let { day(s.end) to it.toDouble() } }
                .groupBy({ it.first }, { it.second }).mapValues { it.value.max() }.filterKeys { it in days }
            // A summary recorded in another time zone starts a few hours off this midnight, on either side.
            val rest = store.restingHrs(start - SUMMARY_SLACK_S, end - SUMMARY_SLACK_S)
                .associate { (ts, bpm) -> day(ts + SUMMARY_SLACK_S) to bpm.toDouble() }
            val active = store.workoutsIn(start, end).filter { it.start in start until end }
                .groupBy { day(it.start) }.mapValues { (_, w) -> w.sumOf { (it.durationS ?: (it.end - it.start).toInt()) / 60.0 } }
            // A day the band recorded without a workout is a real zero; a day with no data at all is unknown.
            val known = sleep.keys + rest.keys + active.keys
            return DailyMeasures(sleep, rest, known.associateWith { active[it] ?: 0.0 })
        }

        private const val SUMMARY_SLACK_S = 3 * 3600L
    }
}
