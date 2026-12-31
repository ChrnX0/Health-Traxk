package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.overview.DayNotes
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the page of the day's notes has said, and whether it helped, so that it doesn't say the same every day. In `files/day_notes.json`, which app backups
 * include: which subject, on which day, and the answer. No measured value.
 */
internal object DayNoteStore {
    private val file = JsonFile("day_notes.json")
    val changes: StateFlow<Long> = file.changes

    /** A year is far more than any rule looks back, and keeps the file small. */
    private const val KEPT_DAYS = 365

    fun all(context: Context): List<DayNotes.Said> = file.read(context).objects(JsonFile.LIST) { o ->
        DayNotes.Said(o.getString("id"), o.getLong("day"), if (o.has("helpful")) o.getBoolean("helpful") else null)
    }

    /** Notes that [ids] were said on [day]. Writes nothing where that is already there. */
    fun said(context: Context, day: Long, ids: List<String>) {
        val before = all(context)
        val new = ids.filter { id -> before.none { it.id == id && it.day == day } }
        if (new.isNotEmpty()) save(context, before.filter { it.day > day - KEPT_DAYS } + new.map { DayNotes.Said(it, day) })
    }

    /** The answer to what was said on [day]; null takes it back. */
    fun answer(context: Context, id: String, day: Long, helpful: Boolean?) {
        save(context, all(context).filterNot { it.id == id && it.day == day } + DayNotes.Said(id, day, helpful))
    }

    private fun save(context: Context, list: List<DayNotes.Said>) = file.edit(context) { root ->
        root.put(JsonFile.LIST, JSONArray(list.map { JSONObject().put("id", it.id).put("day", it.day).putOpt("helpful", it.helpful) }))
    }
}
