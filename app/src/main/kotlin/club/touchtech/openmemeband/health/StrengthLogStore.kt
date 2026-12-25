package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Strength sessions written down on the phone (`files/strength_log.json`, in backups). */
internal object StrengthLogStore {
    private val file = JsonFile("strength_log.json")
    val changes: StateFlow<Long> = file.changes

    fun sessions(context: Context): List<StrengthLog.Session> = parse(file.read(context))

    private fun parse(root: JSONObject): List<StrengthLog.Session> = root.objects("sessions") { o ->
        StrengthLog.Session(
            id = o.getString("id"),
            start = o.getLong("start"),
            note = o.optString("note"),
            exercises = o.objects("exercises") { e ->
                StrengthLog.Exercise(
                    e.getString("name"),
                    e.objects("sets") { s ->
                        StrengthLog.Entry(s.getInt("reps"), if (s.has("kg")) s.getDouble("kg") else null, s.getLong("at"), s.optBoolean("estimated"), s.optBoolean("warmUp"))
                    },
                )
            },
        )
    }

    /**
     * Changes the session that began at [start] in one go, so that a set coming from the band and what is done on its page can't
     * undo each other: that is why there is no way to save one made from what a page drew. [change] gets an empty session when
     * there's none. One left without sets goes, unless it has a note, or was there and is to be [kept] until it is deleted.
     */
    fun change(context: Context, start: Long, kept: Boolean = false, change: (StrengthLog.Session) -> StrengthLog.Session) = file.edit(context) { root ->
        val id = start.toString()
        val old = parse(root).firstOrNull { it.id == id }
        val new = change(old ?: StrengthLog.Session(id, start, emptyList()))
        if (new.setCount > 0 || new.note.isNotEmpty() || kept && old != null) root.put(new) else root.put("sessions", JSONArray(root.others(id)))
    }

    /** Writes the [note] of a session that is still here: one that was deleted meanwhile doesn't come back for it. */
    fun note(context: Context, id: String, note: String) = file.edit(context) { root ->
        parse(root).firstOrNull { it.id == id }?.let { root.put(it.copy(note = note)) }
    }

    /** Moves the session that began at [from], when it's still here, as [StrengthLog.shift] does. */
    fun shift(context: Context, from: Long, start: Long, by: Long, all: Boolean) = file.edit(context) { root ->
        val sessions = parse(root)
        val old = sessions.firstOrNull { it.id == from.toString() } ?: return@edit
        if (from != start && sessions.any { it.id == start.toString() }) return@edit
        root.put("sessions", JSONArray(root.others(old.id)))
        root.put(StrengthLog.shift(old, start, by, all))
    }

    private fun JSONObject.put(session: StrengthLog.Session) {
        val exercises = session.exercises.map { e ->
            val sets = e.sets.map { s ->
                JSONObject().put("reps", s.reps).putOpt("kg", s.kg).put("at", s.at).apply {
                    if (s.estimated) put("estimated", true)
                    if (s.warmUp) put("warmUp", true)
                }
            }
            JSONObject().put("name", e.name).put("sets", JSONArray(sets))
        }
        val entry = JSONObject().put("id", session.id).put("start", session.start).put("note", session.note).put("exercises", JSONArray(exercises))
        put("sessions", JSONArray(others(session.id) + entry))
    }

    fun delete(context: Context, id: String) = file.edit(context) { it.put("sessions", JSONArray(it.others(id))) }

    private fun JSONObject.others(id: String): List<JSONObject> {
        val array = optJSONArray("sessions") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter { it.optString("id") != id }
    }
}
