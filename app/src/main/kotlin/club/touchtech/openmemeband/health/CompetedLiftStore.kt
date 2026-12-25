package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which of the lifts that people compete in the user says that an exercise is, or that it is none of them (`files/competed_lifts.json`, in backups). One
 * that they said nothing of isn't there.
 */
internal object CompetedLiftStore {
    /** A null [lift] is none of them. */
    data class Answer(val lift: Lift?)

    private const val EXERCISES = "exercises"
    private const val EXERCISE = "exercise"
    private const val LIFT = "lift"
    private const val NONE = "NONE"
    private val file = JsonFile("competed_lifts.json")
    val changes: StateFlow<Long> = file.changes

    /** By [StrengthLog.key]: an exercise is one whatever the case of its name, as in the strength log. */
    fun said(context: Context): Map<String, Answer> = file.read(context).objects(EXERCISES) { o ->
        val lift = o.getString(LIFT)
        StrengthLog.key(o.getString(EXERCISE)) to Answer(if (lift == NONE) null else Lift.valueOf(lift))
    }.toMap()

    /** From now on [exercise] is this [lift], or none of them. */
    fun say(context: Context, exercise: String, lift: Lift?) = file.edit(context) { root ->
        val others = root.objects(EXERCISES) { o -> o.takeIf { StrengthLog.key(it.optString(EXERCISE)) != StrengthLog.key(exercise) } }
        root.put(EXERCISES, JSONArray(others + JSONObject().put(EXERCISE, exercise.trim()).put(LIFT, lift?.name ?: NONE)))
    }
}
