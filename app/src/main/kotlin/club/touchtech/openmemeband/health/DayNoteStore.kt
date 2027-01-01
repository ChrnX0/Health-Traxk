package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.HealthArea
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the page of the day's notes has said, and whether it helped, so that it doesn't say the same every day. In `files/day_notes.json`, which app backups
 * include: which subject, of which part of the health, on which day, the answer, whether its suggestion was opened and, of a number that changed,
 * where it stood before.
 */
internal object DayNoteStore {
    private val file = JsonFile("day_notes.json")
    val changes: StateFlow<Long> = file.changes

    /** A year is far more than any rule looks back, and keeps the file small. */
    private const val KEPT_DAYS = 365

    /** Kept in memory until the file changes: pages ask for it while they are drawn. */
    val all: (Context) -> List<DayNotes.Said> = file.kept { root ->
        root.objects(JsonFile.LIST) { o ->
            DayNotes.Said(o.getString("id"), HealthArea.valueOf(o.getString("area")), o.getLong("day"), if (o.has("helpful")) o.getBoolean("helpful") else null, o.optBoolean("acted"), if (o.has("before")) DayNotes.Was(o.getDouble("before"), o.getDouble("noticeable")) else null)
        }
    }

    /** Keeps that [notes] were said on [day]. Writes nothing where that is already there. */
    @Synchronized
    fun said(context: Context, day: Long, notes: List<DayNotes.Note>) {
        val before = all(context)
        val new = notes.filter { note -> before.none { it.id == note.id && it.day == day } }
        if (new.isNotEmpty()) save(context, before.filter { it.day > day - KEPT_DAYS } + new.map { DayNotes.Said(it.id, it.area, day, was = it.was) })
    }

    /** The answer to what was said on [day]; null takes it back. */
    @Synchronized
    fun answer(context: Context, note: DayNotes.Note, day: Long, helpful: Boolean?) {
        change(context, note, day) { it.copy(helpful = helpful) }
    }

    /** That the person opened the suggestion of [note]. */
    @Synchronized
    fun acted(context: Context, note: DayNotes.Note, day: Long) {
        change(context, note, day) { it.copy(acted = true) }
    }

    private fun change(context: Context, note: DayNotes.Note, day: Long, how: (DayNotes.Said) -> DayNotes.Said) {
        val before = all(context)
        val old = before.firstOrNull { it.id == note.id && it.day == day } ?: DayNotes.Said(note.id, note.area, day, was = note.was)
        save(context, before.filterNot { it.id == note.id && it.day == day } + how(old))
    }

    private fun save(context: Context, list: List<DayNotes.Said>) = file.edit(context) { root ->
        root.put(JsonFile.LIST, JSONArray(list.map { JSONObject().put("id", it.id).put("area", it.area.name).put("day", it.day).putOpt("helpful", it.helpful).apply {
            if (it.acted) put("acted", true)
            it.was?.let { was -> put("before", was.before).put("noticeable", was.noticeable) }
        } }))
    }
}
