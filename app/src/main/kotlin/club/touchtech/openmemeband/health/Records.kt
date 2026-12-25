package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.BestTimes.Distance
import club.touchtech.openmemeband.protocol.activity.RecordProgress
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords
import club.touchtech.openmemeband.protocol.activity.latest
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The records of a [sport]: [of] its workouts as a whole, and the best [times] over the usual distances, wherever in a workout they were. */
internal data class SportRecords(val sport: Sports.Sport, val of: WorkoutRecords.Sport, val times: List<RecordProgress<Distance>>) {
    /** When the last workout to beat one of them began. */
    fun latest(): Long? = listOfNotNull(of.records.latest(), times.latest()).maxOrNull()
}

/**
 * The records of each sport, in the numbers that the page of each workout shows, with the best [times] of each one. The workouts begun at [leftOut]
 * count for none. A climb counts only in the sports where nothing but the body does it, so not on skis.
 */
internal fun List<HealthStore.Workout>.records(leftOut: Set<Long>, times: Map<Long, List<BestTimes.Time>>): List<SportRecords> {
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
    val codes = entries.associate { it.start to it.sport }
    return WorkoutRecords.of(entries).map { of -> SportRecords(byCode.getValue(of.code), of, BestTimes.records(times.filterKeys { codes[it] == of.code })) }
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
