package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.SportZones
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The user's heart-rate zones per sport, every version kept (`files/sport_zones.json`, in backups). */
internal object SportZonesStore {
    private val file = JsonFile("sport_zones.json")
    val changes: StateFlow<Long> = file.changes

    fun all(context: Context): List<SportZones.Version> = file.read(context).objects("versions") { o ->
        val limits = o.optJSONArray("limits")?.let { a -> List(a.length()) { a.getInt(it) } }
        if (limits != null && !SportZones.valid(limits)) return@objects null
        SportZones.Version(
            sport = o.getInt("sport"),
            from = o.getLong("from"),
            savedAt = o.getLong("savedAt"),
            method = SportZones.Method.valueOf(o.getString("method")),
            limits = limits,
            maxHr = o.intOrNull("maxHr"),
            restingHr = o.intOrNull("restingHr"),
        )
    }

    fun add(context: Context, version: SportZones.Version) = file.edit(context) { root ->
        val versions = root.optJSONArray("versions") ?: JSONArray().also { root.put("versions", it) }
        versions.put(
            JSONObject()
                .put("sport", version.sport)
                .put("from", version.from)
                .put("savedAt", version.savedAt)
                .put("method", version.method.name)
                .putOpt("limits", version.limits?.let { JSONArray(it) })
                .putOpt("maxHr", version.maxHr)
                .putOpt("restingHr", version.restingHr),
        )
    }
}
