package club.touchtech.openmemeband.health

import android.content.Context
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Suggested workouts the user waved away, as times only (`files/workout_suggestions.json`, in backups). */
internal object WorkoutSuggestionStore {
    private val file = JsonFile("workout_suggestions.json")
    val changes: StateFlow<Long> = file.changes

    fun dismissed(context: Context): List<LongRange> =
        file.read(context).objects("dismissed") { o -> o.getLong("start")..o.getLong("end") }

    /** Remembers [span]; ones too old to be suggested again are dropped. */
    fun dismiss(context: Context, span: LongRange, keepAfter: Long) = file.edit(context) { root ->
        val kept = root.objects("dismissed") { o -> o.getLong("start")..o.getLong("end") }.filter { it.last >= keepAfter } + listOf(span)
        root.put("dismissed", JSONArray(kept.map { JSONObject().put("start", it.first).put("end", it.last) }))
    }
}
