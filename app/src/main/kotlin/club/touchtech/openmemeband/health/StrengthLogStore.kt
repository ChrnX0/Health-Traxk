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

    fun sessions(context: Context): List<StrengthLog.Session> = file.read(context).objects("sessions") { o ->
        StrengthLog.Session(
            id = o.getString("id"),
            start = o.getLong("start"),
            note = o.optString("note"),
            exercises = o.objects("exercises") { e ->
                StrengthLog.Exercise(
                    e.getString("name"),
                    e.objects("sets") { s -> StrengthLog.Entry(s.getInt("reps"), if (s.has("kg")) s.getDouble("kg") else null, s.getLong("at")) },
                )
            },
        )
    }

    fun save(context: Context, session: StrengthLog.Session) = file.edit(context) { root ->
        val exercises = session.exercises.map { e ->
            JSONObject().put("name", e.name).put("sets", JSONArray(e.sets.map { JSONObject().put("reps", it.reps).putOpt("kg", it.kg).put("at", it.at) }))
        }
        val entry = JSONObject().put("id", session.id).put("start", session.start).put("note", session.note).put("exercises", JSONArray(exercises))
        root.put("sessions", JSONArray(root.others(session.id) + entry))
    }

    fun delete(context: Context, id: String) = file.edit(context) { it.put("sessions", JSONArray(it.others(id))) }

    private fun JSONObject.others(id: String): List<JSONObject> {
        val array = optJSONArray("sessions") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter { it.optString("id") != id }
    }
}
