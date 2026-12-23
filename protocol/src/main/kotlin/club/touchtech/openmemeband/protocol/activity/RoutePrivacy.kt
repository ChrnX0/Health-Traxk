package club.touchtech.openmemeband.protocol.activity

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hides the parts of a workout GPS route near chosen privacy zones or near where it starts and ends.
 * Idea 061: Route privacy by zone before sharing GPX/TCX/FIT.
 */
public object RoutePrivacy {
    public data class Point(val lat: Double, val lon: Double)

    public data class Zone(val lat: Double, val lon: Double, val radiusMeters: Double)

    /** Drops every point near the start or the end, also where the route comes by again midway. */
    public fun <T> maskEndpoints(
        points: List<T>,
        radiusMeters: Double,
        lat: (T) -> Double,
        lon: (T) -> Double,
    ): List<T> {
        if (points.size < 2 || radiusMeters <= 0.0) return points
        return maskZones(points, listOf(points.first(), points.last()).map { Zone(lat(it), lon(it), radiusMeters) }, lat, lon)
    }

    public fun <T> maskZones(
        points: List<T>,
        zones: List<Zone>,
        lat: (T) -> Double,
        lon: (T) -> Double,
    ): List<T> {
        if (zones.isEmpty()) return points
        return points.filter { point ->
            zones.none { zone ->
                zone.radiusMeters > 0.0 && distanceMeters(zone.lat, zone.lon, lat(point), lon(point)) <= zone.radiusMeters
            }
        }
    }

    public fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadius = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt((1 - a).coerceAtLeast(0.0)))
        return earthRadius * c
    }
}
