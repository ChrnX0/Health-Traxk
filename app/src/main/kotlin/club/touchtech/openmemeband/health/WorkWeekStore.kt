package club.touchtech.openmemeband.health

import android.content.Context
import java.time.DayOfWeek
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

/** The weekdays without work or school (`files/work_week.json`, in backups), which the sleep metrics compare with the others. */
internal object WorkWeekStore {
    val WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    private val file = JsonFile("work_week.json")
    val changes: StateFlow<Long> = file.changes

    /** The weekend until the user says otherwise. */
    fun free(context: Context): Set<DayOfWeek> {
        val days = file.read(context).optJSONArray("free") ?: return WEEKEND
        return (0 until days.length()).mapNotNull { days.optInt(it).takeIf { d -> d in 1..7 }?.let(DayOfWeek::of) }.toSet()
    }

    fun setFree(context: Context, days: Set<DayOfWeek>) = file.edit(context) { root -> root.put("free", JSONArray(days.map { it.value }.sorted())) }
}
