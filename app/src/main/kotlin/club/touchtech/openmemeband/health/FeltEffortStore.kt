package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Answer
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Given
import club.touchtech.openmemeband.protocol.data.Span
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** What the user answered on how hard each workout was: a number, or none (`files/felt_effort.json`, in backups). */
internal object FeltEffortStore {
    private const val RATINGS = "ratings"
    private const val START = "start"
    private const val END = "end"
    private const val RATING = "rating"
    private const val AT = "at"
    private val file = JsonFile("felt_effort.json")
    val changes: StateFlow<Long> = file.changes

    fun answers(context: Context): List<Answer> = file.read(context).objects(RATINGS) { o ->
        val rating = if (o.has(RATING)) o.getInt(RATING) else null
        Answer(o.workout(), rating, o.optLong(AT)).takeIf { it.workout.start > 0 && (rating == null || rating in FeltEffort.SCALE) }
    }

    fun given(context: Context): List<Given> = answers(context).mapNotNull { a -> a.rating?.let { Given(a.workout, it) } }

    /**
     * The number of [workout] from now on. When [rating] is null it is left without one, which is an answer too, for nobody to ask again. What was said of
     * another record of the same session goes.
     */
    fun rate(context: Context, workout: Span, rating: Int?, now: Long = System.currentTimeMillis() / 1000) {
        val before = answers(context).filter { FeltEffort.same(it.workout, workout) }
        if (rating == null && before.isNotEmpty() && before.all { it.rating == null }) return
        file.edit(context) { root ->
            val own = JSONObject().put(START, workout.start).put(END, workout.end).put(AT, now)
            if (rating != null) own.put(RATING, rating)
            root.put(RATINGS, JSONArray(root.without { FeltEffort.same(it, workout) } + own))
        }
    }

    /** Takes away what was said of [workout], which is gone itself. */
    fun forget(context: Context, workout: Span) = remove(context) { FeltEffort.same(it, workout) }

    /** Takes away what was said of the workouts that began from [from] to [to]. */
    fun deleteRange(context: Context, from: Long, to: Long) = remove(context) { it.start in from..to }

    private fun remove(context: Context, gone: (Span) -> Boolean) {
        if (file.read(context).objects(RATINGS) { it.workout() }.none(gone)) return
        file.edit(context) { root -> root.put(RATINGS, JSONArray(root.without(gone))) }
    }

    /** The answers but those of the workouts that are [gone], as they were written, by a newer version too. */
    private fun JSONObject.without(gone: (Span) -> Boolean): List<JSONObject> = objects(RATINGS) { o -> o.takeUnless { gone(it.workout()) } }

    private fun JSONObject.workout() = Span(getLong(START), getLong(END))
}
