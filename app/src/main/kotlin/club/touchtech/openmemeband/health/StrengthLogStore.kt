package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Strength sessions written down on the phone and on the wrist (`files/strength_log.json`, in backups). One is asked for by when it began, or by any other
 * start that it goes by ([StrengthLog.Session.isOf]): a page opened before a set of the wrist came goes on knowing it by its own.
 */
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
                        StrengthLog.Entry(
                            s.getInt("reps"), if (s.has("kg")) s.getDouble("kg") else null, s.getLong("at"),
                            s.optBoolean("estimated"), s.optBoolean("warmUp"), s.optBoolean("wrist"), s.optBoolean("later"),
                            s.optJSONArray("said")?.let { StrengthLog.Said(it.getLong(0), it.getLong(1)) },
                            if (s.has("stopped")) s.getLong("stopped") else null,
                        )
                    },
                )
            },
            starts = o.optJSONArray("starts")?.let { all -> List(all.length()) { all.getLong(it) } }.orEmpty(),
            doneAt = if (o.has("doneAt")) o.getLong("doneAt") else null,
        )
    }

    /**
     * Changes the session of [start] in one go, so that a set coming from the band and what is done on its page can't undo each other: that is why there is
     * no way to save one made from what a page drew. [change] gets an empty session when there's none. One left without sets goes, unless it has a note, or
     * was there and is to be [kept] until it is deleted. Gives back when the session begins now.
     */
    fun change(context: Context, start: Long, kept: Boolean = false, change: (StrengthLog.Session) -> StrengthLog.Session): Long =
        change(context, { all -> all.firstOrNull { it.isOf(start) } ?: StrengthLog.Session(start.toString(), start, emptyList()) }, kept, change)

    /** The same of the session that [find] picks among those there are by then, or begins. */
    fun change(
        context: Context, find: (List<StrengthLog.Session>) -> StrengthLog.Session, kept: Boolean = false, change: (StrengthLog.Session) -> StrengthLog.Session,
    ): Long {
        var start = 0L
        file.edit(context) { root ->
            val sessions = parse(root)
            val found = find(sessions)
            val new = change(found)
            val stays = new.setCount > 0 || new.note.isNotEmpty() || kept && sessions.any { found.isOf(it.start) }
            if (stays) root.put(new) else root.put("sessions", JSONArray(root.others(new)))
            start = new.start
        }
        return start
    }

    /** Writes the [note] of a session that is still here: one that was deleted meanwhile doesn't come back for it. */
    fun note(context: Context, id: String, note: String) = file.edit(context) { root -> parse(root).of(id)?.let { root.put(it.copy(note = note)) } }

    /** Moves the sets of the workout that the wrist [said] to have begun then in the session of [from], when it's still here, as [StrengthLog.shift] does. */
    fun shift(context: Context, from: Long, start: Long, by: Long, all: Boolean, said: Long) = file.edit(context) { root ->
        val sessions = parse(root)
        val old = sessions.firstOrNull { it.isOf(from) } ?: return@edit
        if (sessions.any { it.id != old.id && it.isOf(start) }) return@edit
        root.put(StrengthLog.shift(old, start, by, all, from, said))
    }

    /** Makes one session of those of [one] and [other], as [StrengthLog.join] does, when both are still here and aren't one already. */
    fun join(context: Context, one: Long, other: Long) = file.edit(context) { root ->
        val sessions = parse(root)
        val (a, b) = listOf(one, other).map { start -> sessions.firstOrNull { it.isOf(start) } ?: return@edit }
        if (a.id != b.id) root.put(StrengthLog.join(a, b))
    }

    fun delete(context: Context, id: String) = file.edit(context) { root ->
        val gone = parse(root).of(id) ?: return@edit
        root.put("sessions", JSONArray(root.others(gone)))
    }

    private fun List<StrengthLog.Session>.of(id: String): StrengthLog.Session? = firstOrNull { s -> s.id == id || id.toLongOrNull()?.let(s::isOf) == true }

    /** Writes [session] down in the place of the one it was made from, by whichever start that one went. */
    private fun JSONObject.put(session: StrengthLog.Session) {
        val exercises = session.exercises.map { e ->
            val sets = e.sets.map { s ->
                JSONObject().put("reps", s.reps).putOpt("kg", s.kg).put("at", s.at).apply {
                    if (s.estimated) put("estimated", true)
                    if (s.warmUp) put("warmUp", true)
                    if (s.wrist) put("wrist", true)
                    if (s.later) put("later", true)
                    s.stopped?.let { put("stopped", it) }
                    s.said?.let { put("said", JSONArray(listOf(it.start, it.at))) }
                }
            }
            JSONObject().put("name", e.name).put("sets", JSONArray(sets))
        }
        val entry = JSONObject().put("id", session.id).put("start", session.start).put("note", session.note).put("exercises", JSONArray(exercises))
        if (session.starts.isNotEmpty()) entry.put("starts", JSONArray(session.starts))
        entry.putOpt("doneAt", session.doneAt)
        put("sessions", JSONArray(others(session) + entry))
    }

    /** What the file holds of the other sessions, also of one that can't be read. */
    private fun JSONObject.others(session: StrengthLog.Session): List<JSONObject> {
        val array = optJSONArray("sessions") ?: return emptyList()
        val own = session.starts.map { it.toString() } + session.id
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter { it.optString("id") !in own }
    }
}
