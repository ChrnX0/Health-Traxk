package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.RestingVo2.Exercise
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow

/** How much exercise the user says that they get in a usual week, one of the study's own answers (`files/weekly_exercise.json`, in backups). */
internal object WeeklyExerciseStore {
    private const val AMOUNT = "amount"
    private const val DAY = "day"
    private val file = JsonFile("weekly_exercise.json")
    val changes: StateFlow<Long> = file.changes

    /** What they said on [day]. */
    data class Answer(val exercise: Exercise, val day: LocalDate)

    /** The last answer; null before the first one, or where the file holds none that is known. */
    fun answer(context: Context): Answer? = file.read(context).let { o ->
        runCatching { Answer(Exercise.valueOf(o.getString(AMOUNT)), LocalDate.parse(o.getString(DAY))) }.getOrNull()
    }

    fun say(context: Context, exercise: Exercise, day: LocalDate) =
        file.edit(context) { it.put(AMOUNT, exercise.name).put(DAY, day.toString()) }
}
