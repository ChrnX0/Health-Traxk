package club.touchtech.openmemeband.health

import android.content.Context
import java.time.DayOfWeek
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The weekdays without work or school (`files/work_week.json`, in backups), which the sleep metrics compare with the others. */
internal object WorkWeekStore {
    val WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    private val file = JsonFile("work_week.json")
    val changes: StateFlow<Long> = file.changes

    /** The weekend until the user says otherwise. */
    fun free(context: Context): Set<DayOfWeek> = free(file.read(context))

    private fun free(root: JSONObject): Set<DayOfWeek> {
        val days = root.optJSONArray("free") ?: return WEEKEND
        return (0 until days.length()).mapNotNull { days.optInt(it).takeIf { d -> d in 1..7 }?.let(DayOfWeek::of) }.toSet()
    }

    /** Changes them from what they are at this moment, not from what a page drew. */
    fun change(context: Context, change: (Set<DayOfWeek>) -> Set<DayOfWeek>) = file.edit(context) { root ->
        root.put("free", JSONArray(change(free(root)).map { it.value }.sorted()))
    }
}
