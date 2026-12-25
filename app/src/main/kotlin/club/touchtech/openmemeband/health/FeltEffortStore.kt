package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Given
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The number that the user gave to each workout (`files/felt_effort.json`, in backups). */
internal object FeltEffortStore {
    private const val RATINGS = "ratings"
    private const val START = "start"
    private const val END = "end"
    private const val RATING = "rating"
    private const val AT = "at"
    private val file = JsonFile("felt_effort.json")
    val changes: StateFlow<Long> = file.changes

    fun given(context: Context): List<Given> = file.read(context).objects(RATINGS) { o ->
        Given(o.workout(), o.getInt(RATING)).takeIf { it.workout.start > 0 && it.rating in FeltEffort.SCALE }
    }

    /** The number of [workout] from now on, or none when [rating] is null. One given to another record of the same session goes. */
    fun rate(context: Context, workout: Span, rating: Int?, now: Long = System.currentTimeMillis() / 1000) {
        if (rating == null && given(context).none { it.workout.isOf(workout) }) return
        file.edit(context) { root ->
            val own = rating?.let { JSONObject().put(START, workout.start).put(END, workout.end).put(RATING, it).put(AT, now) }
            root.put(RATINGS, JSONArray(root.without { it.isOf(workout) } + listOfNotNull(own)))
        }
    }

    /** Takes away the numbers of the workouts that began from [from] to [to]. */
    fun deleteRange(context: Context, from: Long, to: Long) {
        if (given(context).none { it.workout.start in from..to }) return
        file.edit(context) { root -> root.put(RATINGS, JSONArray(root.without { it.start in from..to })) }
    }

    /** The numbers but those of the workouts that are [gone], as they were written, by a newer version too. */
    private fun JSONObject.without(gone: (Span) -> Boolean): List<JSONObject> = objects(RATINGS) { o -> o.takeUnless { gone(it.workout()) } }

    private fun JSONObject.workout() = Span(getLong(START), getLong(END))

    private fun Span.isOf(other: Span) = start == other.start || SessionOverlap.same(this, other)
}
