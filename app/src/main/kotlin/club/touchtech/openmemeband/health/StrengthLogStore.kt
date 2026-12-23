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
                    e.objects("sets") { s -> StrengthLog.Entry(s.getInt("reps"), if (s.has("kg")) s.getDouble("kg") else null, s.getLong("at"), s.optBoolean("estimated")) },
                )
            },
        )
    }

    fun save(context: Context, session: StrengthLog.Session) = file.edit(context) { it.put(session) }

    /**
     * Changes the session that began at [start] in one go, so a set coming from the band can't undo what
     * the screen just saved. [change] gets an empty session when there's none; one left without sets goes.
     */
    fun change(context: Context, start: Long, change: (StrengthLog.Session) -> StrengthLog.Session) = file.edit(context) { root ->
        val id = start.toString()
        val old = parse(root).firstOrNull { it.id == id } ?: StrengthLog.Session(id, start, emptyList())
        val new = change(old)
        if (new.setCount == 0) root.put("sessions", JSONArray(root.others(id))) else root.put(new)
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
            JSONObject().put("name", e.name).put("sets", JSONArray(e.sets.map { JSONObject().put("reps", it.reps).putOpt("kg", it.kg).put("at", it.at).apply { if (it.estimated) put("estimated", true) } }))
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
