package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The records of a [sport]. */
internal data class SportRecords(val sport: Sports.Sport, val of: WorkoutRecords.Sport)

/**
 * The records of each sport, in the numbers that the page of each workout shows. The workouts begun at [leftOut] count for none. A climb counts only
 * in the sports where nothing but the body does it, so not on skis.
 */
internal fun List<HealthStore.Workout>.records(leftOut: Set<Long>): List<SportRecords> {
    // Some sports have two codes. With one name, they are one sport.
    val sports = map(Sports::of).associateBy { it.name }
    val entries = filter { it.start !in leftOut }.map { w ->
        val sport = sports.getValue(Sports.of(w).name)
        WorkoutRecords.Entry(
            w.start, sport.code, w.seconds(), w.shownDistance(),
            climbed = w.ascentM?.takeIf { sport.category == Sports.Category.OUTDOOR_DISTANCE }, onFoot = sport.pace,
        )
    }
    val byCode = sports.values.associateBy { it.code }
    return WorkoutRecords.of(entries).map { SportRecords(byCode.getValue(it.code), it) }
}

/**
 * The workouts that the user took out of the records, by when they began (`files/records.json`, in backups): one that was left running, or one
 * measured wrong.
 */
internal object RecordsStore {
    private const val LEFT_OUT = "leftOut"
    private val file = JsonFile("records.json")
    val changes: StateFlow<Long> = file.changes

    fun leftOut(context: Context): Set<Long> = file.read(context).starts()

    fun setCounted(context: Context, start: Long, counted: Boolean) = file.edit(context) { root ->
        root.put(LEFT_OUT, JSONArray(if (counted) root.starts() - start else root.starts() + start))
    }

    private fun JSONObject.starts(): Set<Long> {
        val starts = optJSONArray(LEFT_OUT) ?: return emptySet()
        return (0 until starts.length()).map { starts.optLong(it) }.filter { it > 0 }.toSet()
    }
}
