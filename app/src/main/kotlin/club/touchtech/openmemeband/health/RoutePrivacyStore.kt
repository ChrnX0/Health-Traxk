package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private const val FILE_NAME = "route_privacy.json"
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun load(context: Context): Config {
        val target = file(context)
        if (!target.isFile) return Config()
        return runCatching {
            val root = JSONObject(target.readText())
            val trim = root.optDouble("defaultTrimMeters", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val arr = root.optJSONArray("zones") ?: JSONArray()
            val zones = (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val label = obj.optString("label").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val lat = obj.optDouble("lat", Double.NaN)
                val lon = obj.optDouble("lon", Double.NaN)
                val radius = obj.optDouble("radiusMeters", 0.0)
                if (!lat.isFinite() || !lon.isFinite() || !radius.isFinite() || radius <= 0.0) return@mapNotNull null
                SavedZone(id, label.take(48), lat, lon, radius)
            }
            Config(trim, zones)
        }.getOrDefault(Config())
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
        save(context, current.copy(zones = current.zones + zone))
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
        val root = JSONObject()
            .put("defaultTrimMeters", config.defaultTrimMeters)
            .put("zones", arr)
        val target = file(context)
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(root.toString(2))
        tmp.renameTo(target)
        _changes.value = System.currentTimeMillis()
    }
}
