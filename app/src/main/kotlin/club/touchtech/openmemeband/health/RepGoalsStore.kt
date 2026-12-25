package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** How many repetitions the user goes for in each set of an exercise (`files/rep_goals.json`, in backups). One with no goal isn't there. */
internal object RepGoalsStore {
    private const val GOALS = "goals"
    private const val EXERCISE = "exercise"
    private const val REPS = "reps"
    private val file = JsonFile("rep_goals.json")
    val changes: StateFlow<Long> = file.changes

    /** By [StrengthLog.key]: an exercise is one whatever the case of its name, as in the strength log. */
    fun chosen(context: Context): Map<String, Int> =
        file.read(context).objects(GOALS) { o -> (StrengthLog.key(o.getString(EXERCISE)) to o.getInt(REPS)).takeIf { it.second > 0 } }.toMap()

    /** From now on the user goes for [reps] in each set of [exercise], or for no number in particular. */
    fun choose(context: Context, exercise: String, reps: Int?) = file.edit(context) { root ->
        val others = root.objects(GOALS) { o -> o.takeIf { StrengthLog.key(it.optString(EXERCISE)) != StrengthLog.key(exercise) } }
        val own = reps?.let { JSONObject().put(EXERCISE, exercise.trim()).put(REPS, it) }
        root.put(GOALS, JSONArray(others + listOfNotNull(own)))
    }
}
