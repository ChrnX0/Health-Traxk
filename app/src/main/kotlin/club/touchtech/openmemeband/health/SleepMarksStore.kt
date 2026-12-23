package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepMarks.Kind
import club.touchtech.openmemeband.protocol.activity.SleepMarks.Mark
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Corrections to what kind of session a sleep is (014), in `files/sleep_marks.json` (in backups).
 * [HealthStore.sleeps] applies them; the rows from the band are never changed, so clearing a mark brings
 * the original back.
 */
internal object SleepMarksStore {
    private val file = JsonFile("sleep_marks.json")
    val changes: StateFlow<Long> = file.changes

    /** The parsed marks and the version of the file they came from: every sleep query asks for them. */
    @Volatile private var cached: Pair<Long, List<Mark>>? = null

    fun all(context: Context): List<Mark> {
        val version = file.changes.value
        cached?.takeIf { it.first == version }?.let { return it.second }
        val marks = file.read(context).objects("marks") { o ->
            Mark(o.getLong("start"), o.getLong("end"), Kind.valueOf(o.getString("kind")))
        }
        cached = version to marks
        return marks
    }

    /** Marks the session [start]–[end], or takes its mark away with a null [kind]. */
    fun set(context: Context, start: Long, end: Long, kind: Kind?) = file.edit(context) { root ->
        val marks = all(context)
        val old = SleepMarks.find(marks, start, end)
        val kept = marks.filter { it != old } + listOfNotNull(kind?.let { Mark(start, end, it) })
        root.put(
            "marks",
            JSONArray(kept.map { JSONObject().put("start", it.start).put("end", it.end).put("kind", it.kind.name) }),
        )
    }

    /** Tests delete the file between runs. */
    internal fun forgetCache() {
        cached = null
    }
}
