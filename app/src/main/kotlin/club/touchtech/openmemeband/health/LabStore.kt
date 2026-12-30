package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabSign
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The results of the person's blood and urine tests, as they copied them from their reports. In `files/labs.json`, which app backups include; they go
 * to no Health Connect and to no server. A few dozen lines a year, so the file is written whole.
 */
internal object LabStore {
    private val file = JsonFile("labs.json")
    val changes: StateFlow<Long> = file.changes

    private val results = file.kept { root -> root.objects(JsonFile.LIST, ::read).sortedWith(compareBy({ it.day }, { it.id })) }

    /** Oldest day first, and on one day in the order in which they were noted. */
    fun all(context: Context): List<LabResult> = results(context)

    /**
     * Saves [one]: a new one with [LabResult.id] 0, or over the one with its id. One collection has one result of each test and unit, so another on
     * the same day takes its place; true when one was taken over that way.
     */
    fun put(context: Context, one: LabResult): Boolean {
        var replaced = false
        change(context) { list ->
            val twin = list.filter { it.id != one.id && it.day == one.day && it.series == one.series }
            replaced = twin.isNotEmpty()
            val id = if (one.id != 0L) one.id else maxOf(System.currentTimeMillis(), (list.maxOfOrNull { it.id } ?: 0) + 1)
            list.filterNot { it.id == one.id || it in twin } + one.copy(id = id, name = one.name.trim(), unit = one.unit.trim())
        }
        return replaced
    }

    fun remove(context: Context, id: Long) = change(context) { list -> list.filterNot { it.id == id } }

    /** [days] since 1970, as [LabResult.day]. */
    fun countRange(context: Context, days: LongRange): Int = all(context).count { it.day in days }

    fun deleteRange(context: Context, days: LongRange): Int {
        val gone = countRange(context, days)
        if (gone > 0) {
            change(context) { list -> list.filterNot { it.day in days } }
            // A copy set aside before may hold them too.
            file.forgetDamaged(context)
        }
        return gone
    }

    private fun read(o: JSONObject): LabResult? {
        val marker = o.optString("marker")
        val name = o.optString("name")
        if (marker.isEmpty() && name.isEmpty()) return null
        return LabResult(
            o.getLong("id"), o.getLong("day"), marker, name, o.getDouble("value"), LabSign.of(o.optString("sign")), o.optString("unit"),
            if (o.has("low")) o.getDouble("low") else null, if (o.has("high")) o.getDouble("high") else null,
        )
    }

    private fun change(context: Context, what: (List<LabResult>) -> List<LabResult>) = file.edit(context) { root ->
        val list = JSONArray()
        what(root.objects(JsonFile.LIST, ::read)).sortedWith(compareBy({ it.day }, { it.id })).forEach {
            val o = JSONObject().put("id", it.id).put("day", it.day).put("marker", it.marker).put("name", it.name).put("value", it.value)
                .put("sign", it.sign.key).put("unit", it.unit)
            it.low?.let { low -> o.put("low", low) }
            it.high?.let { high -> o.put("high", high) }
            list.put(o)
        }
        root.put(JsonFile.LIST, list)
    }
}
