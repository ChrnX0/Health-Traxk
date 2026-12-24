package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.features.WeatherFeed
import club.touchtech.openmemeband.features.WeatherPlace
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * The service the app asks for the weather. A place has the degrees it was given, and each day has a highest of its own, so
 * a test can tell which day the band takes for today.
 */
class OpenMeteo(private val now: () -> Instant = Instant::now) {
    private val degrees = ConcurrentHashMap<String, Int>()

    /** With no internet nobody answers. */
    @Volatile var down = false

    /** Runs as a request comes in, on the thread that waits for the answer. */
    @Volatile var onAsked: () -> Unit = {}

    operator fun set(place: WeatherPlace, now: Int) {
        degrees[where(place.latitude)] = now
    }

    fun answer(url: String): String {
        onAsked()
        if (down) throw UnknownHostException(url.substringBefore('?'))
        if ("air-quality" in url) return """{"current":{"us_aqi":40}}"""
        val here = checkNotNull(degrees[url.substringAfter("latitude=").substringBefore('&')]) { "no weather for $url" }
        val zone = ZoneId.systemDefault()
        val today = now().atZone(zone).toLocalDate()
        val days = (0L..6L).map(today::plusDays)
        val hours = (0L until 48L).map { today.atStartOfDay(zone).toEpochSecond() + it * 3_600 }
        return JSONObject()
            .put("utc_offset_seconds", zone.rules.getOffset(now()).totalSeconds)
            .put("current", JSONObject().put("weather_code", 0).put("temperature_2m", here).put("relative_humidity_2m", 50))
            .put("daily", JSONObject().put("weather_code", JSONArray(days.map { 0 })).put("temperature_2m_max", JSONArray(days.map(::high))).put("temperature_2m_min", JSONArray(days.map { 5 })))
            .put("hourly", JSONObject().put("time", JSONArray(hours)).put("weather_code", JSONArray(hours.map { 0 })).put("temperature_2m", JSONArray(hours.map { here })))
            .toString()
    }

    /** From now on [feed] asks this one and not the internet. */
    fun answers(feed: WeatherFeed) = WeatherFeed::class.java.getDeclaredField("web").apply { isAccessible = true }.set(feed, ::answer)

    companion object {
        /** The highest that is expected for [day]. */
        fun high(day: LocalDate) = 40 + day.dayOfMonth

        private fun where(latitude: Double) = "%.4f".format(Locale.ROOT, latitude)
    }
}
