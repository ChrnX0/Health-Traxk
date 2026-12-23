package club.touchtech.openmemeband.health

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local settings for route privacy masking (default endpoint trim radius and custom zones).
 * Excluded from app backups and never logs coordinates.
 * Idea 061: Route privacy by zone before sharing GPX/TCX/FIT.
 */
internal object RoutePrivacyStore {
    data class SavedZone(
        val id: String,
        val label: String,
        val lat: Double,
        val lon: Double,
        val radiusMeters: Double,
    )

    data class Config(
        val defaultTrimMeters: Double = 0.0,
        val zones: List<SavedZone> = emptyList(),
    )

    private val file = JsonFile("route_privacy.json")
    val changes: StateFlow<Long> = file.changes

    fun load(context: Context): Config {
        val root = file.read(context)
        val trim = root.optDouble("defaultTrimMeters", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val zones = root.objects("zones") { obj ->
            val id = obj.optString("id").takeIf(String::isNotBlank) ?: return@objects null
            val label = obj.optString("label").takeIf(String::isNotBlank) ?: return@objects null
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            val radius = obj.optDouble("radiusMeters", 0.0)
            if (!lat.isFinite() || !lon.isFinite() || !radius.isFinite() || radius <= 0.0) return@objects null
            SavedZone(id, label.take(48), lat, lon, radius)
        }
        return Config(trim, zones)
    }

    @Synchronized
    fun setDefaultTrimMeters(context: Context, meters: Double) {
        val current = load(context)
        val clean = if (meters.isFinite() && meters >= 0.0) meters else 0.0
        save(context, current.copy(defaultTrimMeters = clean))
    }

    @Synchronized
    fun addZone(context: Context, label: String, lat: Double, lon: Double, radiusMeters: Double): SavedZone? {
        if (!lat.isFinite() || !lon.isFinite() || !radiusMeters.isFinite() || radiusMeters <= 0.0) return null
        val zone = SavedZone(
            id = UUID.randomUUID().toString(),
            label = label.trim().take(48).ifEmpty { "Zone" },
            lat = lat,
            lon = lon,
            radiusMeters = radiusMeters.coerceIn(50.0, 5_000.0),
        )
        val current = load(context)
        // Asked twice for the same place: one area is enough.
        current.zones.firstOrNull { it.lat == lat && it.lon == lon && it.radiusMeters >= zone.radiusMeters }?.let { return it }
        val others = current.zones.filterNot { it.lat == lat && it.lon == lon }
        save(context, current.copy(zones = others + zone))
        return zone
    }

    @Synchronized
    fun removeZone(context: Context, id: String) {
        val current = load(context)
        val updated = current.zones.filterNot { it.id == id }
        if (updated.size != current.zones.size) save(context, current.copy(zones = updated))
    }

    private fun save(context: Context, config: Config) {
        val arr = JSONArray()
        config.zones.forEach { z ->
            arr.put(
                JSONObject()
                    .put("id", z.id)
                    .put("label", z.label)
                    .put("lat", z.lat)
                    .put("lon", z.lon)
                    .put("radiusMeters", z.radiusMeters),
            )
        }
        file.edit(context) { root ->
            root.put("defaultTrimMeters", config.defaultTrimMeters).put("zones", arr)
        }
    }
}
