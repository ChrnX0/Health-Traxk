package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.overview.HeartScore
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

/** What the person answered for the score of heart health, which no sensor tells. [diet] are the numbers of the food questions that are true of them. */
internal data class HeartAnswers(
    val diet: Set<Int>? = null,
    val nicotine: HeartScore.Nicotine? = null,
    val smokerAtHome: Boolean = false,
    val diabetes: Boolean = false,
    val cholesterolMedicine: Boolean = false,
    val pressureMedicine: Boolean = false,
)

/** In `files/heart_score.json`, which app backups include; they go to no Health Connect and to no server. */
internal object HeartAnswersStore {
    private val file = JsonFile("heart_score.json")
    val changes: StateFlow<Long> = file.changes

    private val answers = file.kept { root ->
        HeartAnswers(
            diet = root.optJSONArray("diet")?.let { list -> (0 until list.length()).mapTo(HashSet()) { list.getInt(it) } },
            nicotine = HeartScore.Nicotine.entries.firstOrNull { it.name == root.optString("nicotine") },
            smokerAtHome = root.optBoolean("smoker_at_home"),
            diabetes = root.optBoolean("diabetes"),
            cholesterolMedicine = root.optBoolean("cholesterol_medicine"),
            pressureMedicine = root.optBoolean("pressure_medicine"),
        )
    }

    fun read(context: Context): HeartAnswers = answers(context)

    fun save(context: Context, new: HeartAnswers) = file.edit(context) { root ->
        new.diet?.let { root.put("diet", JSONArray(it.sorted())) } ?: root.remove("diet")
        new.nicotine?.let { root.put("nicotine", it.name) } ?: root.remove("nicotine")
        root.put("smoker_at_home", new.smokerAtHome).put("diabetes", new.diabetes)
            .put("cholesterol_medicine", new.cholesterolMedicine).put("pressure_medicine", new.pressureMedicine)
    }
}
