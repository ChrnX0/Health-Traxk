package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** How long the user rests after a set of each exercise, and whether the end of it is told (`files/rest_times.json`, in backups). */
internal object RestTimesStore {
    private const val TIMES = "times"
    private const val EXERCISE = "exercise"
    private const val WARM_UP = "warmUp"
    private const val SECONDS = "seconds"
    private const val SILENT = "silent"
    private val file = JsonFile("rest_times.json")
    val changes: StateFlow<Long> = file.changes

    /** What was chosen so far, the last one at the end: see [RestTimes.after]. */
    fun choices(context: Context): List<RestTimes.Choice> = file.read(context).choices()

    fun choose(context: Context, exercise: String, warmUp: Boolean, seconds: Int) = file.edit(context) { root ->
        val times = RestTimes.chosen(root.choices(), exercise, warmUp, seconds)
        root.put(TIMES, JSONArray(times.map { JSONObject().put(EXERCISE, it.exercise).put(WARM_UP, it.warmUp).put(SECONDS, it.seconds) }))
    }

    /** Whether the end of a rest is told outside the page of the session: it is, until the user switches that off. */
    fun tells(context: Context): Boolean = !file.read(context).optBoolean(SILENT)

    fun setTells(context: Context, on: Boolean) = file.edit(context) { if (on) it.remove(SILENT) else it.put(SILENT, true) }

    private fun JSONObject.choices(): List<RestTimes.Choice> = objects(TIMES) { o ->
        RestTimes.Choice(o.getString(EXERCISE), o.optBoolean(WARM_UP), o.getInt(SECONDS)).takeIf { it.seconds in 1..StrengthLog.MAX_REST_S }
    }
}
