package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles.Trained
import club.touchtech.openmemeband.protocol.activity.Muscle
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the user says that an exercise trains, where that isn't what the app makes of its name (`files/exercise_muscles.json`, in backups). An exercise is one
 * whatever the case of its name, as in the strength log.
 */
internal object ExerciseMusclesStore {
    private const val EXERCISES = "exercises"
    private const val NAME = "name"
    private const val MAIN = "main"
    private const val HELP = "help"
    private val file = JsonFile("exercise_muscles.json")
    val changes: StateFlow<Long> = file.changes

    /** By [StrengthLog.key]. An exercise that trains none of the muscles is there too, with none. */
    fun chosen(context: Context): Map<String, Trained> = file.read(context).chosen()

    /** Changes what the exercise called [name] trains, from what it is taken to train now. Coming back to what the app says is no choice any more. */
    fun change(context: Context, name: String, change: (Trained) -> Trained) = file.edit(context) { root ->
        val says = ExerciseMuscles.of(name)
        val now = change(root.chosen()[StrengthLog.key(name)] ?: says ?: Trained(emptySet()))
        root.say(name, now.takeIf { it != says })
    }

    /** Back to what the app says of the exercise called [name]. */
    fun undo(context: Context, name: String) = file.edit(context) { root -> root.say(name, null) }

    private fun JSONObject.chosen(): Map<String, Trained> = objects(EXERCISES) { o -> StrengthLog.key(o.getString(NAME)) to Trained(o.muscles(MAIN), o.muscles(HELP)) }.toMap()

    /** Replaces what is said of one exercise. The others stay as they were written, by a newer version too. */
    private fun JSONObject.say(name: String, trained: Trained?) {
        val others = objects(EXERCISES) { o -> o.takeIf { StrengthLog.key(it.optString(NAME)) != StrengthLog.key(name) } }
        val own = trained?.let { JSONObject().put(NAME, name.trim()).put(MAIN, it.main.names()).put(HELP, it.help.names()) }
        put(EXERCISES, JSONArray(others + listOfNotNull(own)))
    }

    private fun Set<Muscle>.names() = JSONArray(map { it.name })

    /** A muscle that this version doesn't know is left out. */
    private fun JSONObject.muscles(key: String): Set<Muscle> {
        val names = optJSONArray(key) ?: return emptySet()
        return (0 until names.length()).mapNotNull { i -> Muscle.entries.firstOrNull { it.name == names.optString(i) } }.toSet()
    }
}
