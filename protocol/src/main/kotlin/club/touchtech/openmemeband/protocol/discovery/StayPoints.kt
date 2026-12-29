package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.RoutePrivacy
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Where a person stopped for a while, out of where their phone was found every few minutes. The way between two places is no part of it, so nobody has to
 * keep it.
 */
public object StayPoints {
    /** Where the phone was at [at], give or take [within] metres. */
    public data class Fix(val at: Long, val lat: Double, val lon: Double, val within: Double)

    /** One time that the phone stayed around a point. [over] once it was found elsewhere. */
    public data class Stop(val span: Span, val lat: Double, val lon: Double, val over: Boolean)

    public data class Place(val id: Long, val lat: Double, val lon: Double)

    /** A fix that may be off by more than this doesn't tell a place from the next. */
    public const val MOST_OFF_M: Double = 200.0

    /** As far apart as this it is still the same stop: a building and its yard, with fixes that are off by some tens of metres. */
    public const val NEAR_M: Double = 150.0

    /** A stop this close to a known place is there. */
    public const val SAME_PLACE_M: Double = 200.0

    /** Less than this is a light, a queue or a shop on the way. */
    public const val LEAST_S: Long = 20 * 60L

    /**
     * With no fix for longer than this nobody knows where the phone was. Until then it is taken to have stayed where it was found before and after: Android
     * looks for no place while the phone lies still.
     */
    public const val MOST_BLIND_S: Long = 12 * 3600L

    /** At this hour people are at home, unless they are away for the night. */
    private const val NIGHT_HOUR = 3
    private const val LEAST_NIGHTS = 3

    /** From the [fixes], in order. The last stop may still go on. */
    public fun of(fixes: List<Fix>): List<Stop> {
        val good = fixes.filter { it.within <= MOST_OFF_M }
        val stops = ArrayList<Stop>()
        var from = 0
        while (from < good.size) {
            var lat = good[from].lat
            var lon = good[from].lon
            var count = 1
            var last = from
            var next = from + 1
            // One fix far away may be wrong. A second one in a row isn't.
            while (next < good.size && next - last <= 2 && good[next].at - good[last].at <= MOST_BLIND_S) {
                val fix = good[next]
                if (metres(lat, lon, fix.lat, fix.lon) <= NEAR_M) {
                    count++
                    lat += (fix.lat - lat) / count
                    lon += (fix.lon - lon) / count
                    last = next
                }
                next++
            }
            val span = Span(good[from].at, good[last].at)
            if (span.seconds >= LEAST_S) {
                stops += Stop(span, lat, lon, over = next - last > 2 || next < good.size)
                from = last + 1
            } else {
                from++
            }
        }
        return stops
    }

    /** The place that a stop at this point was at, out of those that are known. */
    public fun placeOf(lat: Double, lon: Double, known: List<Place>): Place? =
        known.map { it to metres(lat, lon, it.lat, it.lon) }.filter { it.second <= SAME_PLACE_M }.minByOrNull { it.second }?.first

    /** The place that the person sleeps at: the one where they were on the most nights. Null while too few of them tell. */
    public fun home(stays: List<LifeMoments.Stay>, zone: ZoneId): Long? {
        val nights = HashMap<Long, HashSet<LocalDate>>()
        for ((span, place) in stays) {
            var day = Instant.ofEpochSecond(span.start).atZone(zone).toLocalDate()
            while (true) {
                val night = day.atTime(NIGHT_HOUR, 0).atZone(zone).toEpochSecond()
                if (night > span.end) break
                if (night >= span.start) nights.getOrPut(place, ::HashSet) += day
                day = day.plusDays(1)
            }
        }
        return nights.entries.filter { it.value.size >= LEAST_NIGHTS }.maxByOrNull { it.value.size }?.key
    }

    private fun metres(lat: Double, lon: Double, otherLat: Double, otherLon: Double): Double =
        RoutePrivacy.distanceMeters(lat, lon, otherLat, otherLon)
}
