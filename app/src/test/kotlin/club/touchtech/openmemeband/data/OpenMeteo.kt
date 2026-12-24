package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.features.WeatherFeed
import club.touchtech.openmemeband.features.WeatherPlace
import java.net.URLDecoder
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject

/**
 * The service the app asks for the weather. A place has the degrees it was given, under rain where it is cold and a clear sky
 * where it is hot, an air as bad as it is hot, and is 760 m above the sea. Each day has a highest of its own, and each hour as many
 * degrees as its number, so a test can tell which day the band takes for today, and which hour for this one. Of the weather of now
 * it says only what it was asked. Asked for one place it answers with an object, and for several with a list of them in the same
 * order (seen on api.open-meteo.com on 2026-12-24).
 */
class OpenMeteo(private val now: () -> Instant = Instant::now) {
    private val degrees = ConcurrentHashMap<String, Int>()

    /** With no internet nobody answers. */
    @Volatile var down = false

    /** It may know how the weather is now, and not what the next days will be like. */
    @Volatile var knowsDays = true

    /** How many places each forecast was asked for, oldest first. */
    val asked = CopyOnWriteArrayList<Int>()

    /** Runs as a request comes in, on the thread that waits for the answer. */
    @Volatile var onAsked: () -> Unit = {}

    /** The towns its search knows. */
    private val towns = CopyOnWriteArrayList<WeatherPlace>()

    /** From now on it knows [place], where it is [now] degrees. */
    operator fun set(place: WeatherPlace, now: Int) {
        degrees[where(place.latitude)] = now
        if (place !in towns) towns += place
    }

    fun answer(url: String): String {
        onAsked()
        if ("geocoding" in url) return search(url)
        val places = url.substringAfter("latitude=").substringBefore('&').split(',')
        val airOnly = "air-quality" in url
        if (!airOnly) asked += places.size
        if (down) throw UnknownHostException(url.substringBefore('?'))
        val wanted = url.substringAfter("current=").substringBefore('&').split(',').toSet()
        val answers = places.map { place -> degrees[place]?.let { if (airOnly) JSONObject().put("current", JSONObject().put("us_aqi", it)) else forecast(it, wanted) } }
        if (places.size == 1) return checkNotNull(answers.single()) { "no weather for $url" }.toString()
        // Of a place it knows nothing about, it says nothing.
        return JSONArray(answers.mapIndexed { i, answer -> (answer ?: JSONObject()).apply { if (i > 0) put("location_id", i) } }).toString()
    }

    /** Towns whose name begins with what was typed. With none there is no list of results, instead of an empty one. */
    private fun search(url: String): String {
        if (down) throw UnknownHostException(url.substringBefore('?'))
        val typed = URLDecoder.decode(url.substringAfter("name=").substringBefore('&'), "UTF-8")
        val found = towns.filter { it.name.startsWith(typed, ignoreCase = true) }.map { town ->
            val parts = town.name.split(", ")
            JSONObject().put("name", parts.first()).put("latitude", town.latitude).put("longitude", town.longitude).apply {
                if (parts.size > 2) put("admin1", parts[1])
                if (parts.size > 1) put("country", parts.last())
            }
        }
        return JSONObject().put("generationtime_ms", 0.4).apply { if (found.isNotEmpty()) put("results", JSONArray(found)) }.toString()
    }

    private fun forecast(here: Int, wanted: Set<String>): JSONObject {
        val zone = ZoneId.systemDefault()
        val today = now().atZone(zone).toLocalDate()
        val days = (0L..6L).map(today::plusDays)
        val hours = (0L until 48L).map { today.atStartOfDay(zone).toEpochSecond() + it * 3_600 }
        val current = mapOf(
            "weather_code" to if (here < 15) 61 else if (here < 25) 3 else 0,
            "temperature_2m" to here,
            "relative_humidity_2m" to 50,
            "pressure_msl" to 1016.2,
            "surface_pressure" to 926.4,
        )
        return JSONObject()
            .put("utc_offset_seconds", zone.rules.getOffset(now()).totalSeconds)
            .put("current", JSONObject(current.filterKeys { it in wanted }))
            .put("daily", JSONObject().put("weather_code", JSONArray(days.map { 0 })).put("temperature_2m_max", JSONArray(days.map { if (knowsDays) high(it) else JSONObject.NULL })).put("temperature_2m_min", JSONArray(days.map { 5 })))
            .put("hourly", JSONObject().put("time", JSONArray(hours)).put("weather_code", JSONArray(hours.map { 0 })).put("temperature_2m", JSONArray(hours.map { Instant.ofEpochSecond(it).atZone(zone).hour })))
    }

    /** From now on [feed] asks this one and not the internet. */
    fun answers(feed: WeatherFeed) = WeatherFeed::class.java.getDeclaredField("web").apply { isAccessible = true }.set(feed, ::answer)

    companion object {
        /** The highest that is expected for [day]. */
        fun high(day: LocalDate) = 40 + day.dayOfMonth

        private fun where(latitude: Double) = "%.4f".format(Locale.ROOT, latitude)
    }
}
