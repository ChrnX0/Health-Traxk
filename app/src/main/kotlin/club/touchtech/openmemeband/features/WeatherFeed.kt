package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.CurrentWeather
import club.touchtech.openmemeband.protocol.features.DailyWeather
import club.touchtech.openmemeband.protocol.features.HourlyWeather
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import club.touchtech.openmemeband.protocol.features.WeatherMeta
import club.touchtech.openmemeband.protocol.features.clip
import club.touchtech.openmemeband.protocol.rules.Elapsed
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What we last fetched, in the shape the band wants. */
data class WeatherSnapshot(
    val place: WeatherPlace,
    val fetchedAt: Instant,
    val current: CurrentWeather,
    val daily: List<DailyWeather>,
    val hourly: List<HourlyWeather>,
    val offset: ZoneOffset,
) {
    /** What it calls now is no older than [span], and what it calls today still is. */
    internal fun holds(span: Long, now: Instant): Boolean = Elapsed.within(now.toEpochMilli(), fetchedAt.toEpochMilli(), span) &&
        fetchedAt.atOffset(offset).toLocalDate() == now.atOffset(offset).toLocalDate()
}

/** Out of [last], what a screen may show as the weather of [now]: of the place that is chosen, and not of hours ago. */
internal fun FeatureState.weatherNow(last: WeatherSnapshot?, now: Instant): WeatherSnapshot? = last?.takeIf { weatherOn && it.place == weatherPlace && it.holds(SHOWN_MS, now) }

/** [WeatherFeed.failedFor] is the place that is chosen, and not one it was asked for before. */
internal fun FeatureState.weatherFailed(failedFor: WeatherPlace?): Boolean = weatherOn && failedFor != null && failedFor == weatherPlace

private const val SHOWN_MS = 60 * 60_000L

/**
 * Weather for the band, from Open-Meteo (free, no key): forecast, current conditions and AQI.
 * One location, ours; leftovers from other apps are removed from the band so it stops asking for them.
 * In follow mode that location is wherever the phone was last found (see [follow]).
 */
class WeatherFeed(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val settings: () -> FeatureState,
    private val update: ((FeatureState) -> FeatureState) -> Unit,
    private val web: (String) -> String = Companion::get,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Instant = Instant::now,
) {
    private val _snapshot = MutableStateFlow<WeatherSnapshot?>(null)
    val snapshot: StateFlow<WeatherSnapshot?> = _snapshot.asStateFlow()

    private val _failedFor = MutableStateFlow<WeatherPlace?>(null)

    /** The place whose weather was last asked for in vain. Null once it came, for that place or another. */
    val failedFor: StateFlow<WeatherPlace?> = _failedFor.asStateFlow()
    @Volatile private var lastError: String? = null

    private val fetchLock = Mutex()
    private var pushes = 0
    private var requests = 0
    private var moves = 0

    /** The place on the band's list, or null while the weather is off. */
    private val wanted: WeatherLocation?
        get() = settings().takeIf { it.weatherOn }?.weatherPlace?.let { WeatherLocation(codeFor(it), it.name.clip(40)) }

    /** Last time a band request made us push, per code; a safety net against request/push loops. */
    private val lastAnswered = ConcurrentHashMap<String, Long>()

    /** Requests for its places that the band hasn't answered on this connection, and how often it was asked again for that. */
    private val unanswered = AtomicInteger()
    @Volatile private var repeats = 0

    /**
     * After login, and once the switch, the place or the units change: units, then tidy the band's location list (answered in
     * [onBand]). With the weather off the list is asked for too, as the band may have our place on it.
     */
    fun onReady() {
        repeats = 0
        askForPlaces()
    }

    private fun askForPlaces() {
        if (wanted != null) connection.send(Weather.setPrefs(settings().fahrenheit), "weather units")
        unanswered.incrementAndGet()
        connection.send(Weather.locationsRequest(), "weather locations request")
    }

    /** What was on its way may never have got there. */
    fun onDisconnected() {
        unanswered.set(0)
        lastAnswered.clear()
        lastPushed = null
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.WeatherLocations -> tidyLocations(event)
            is Incoming.WeatherRequest -> {
                requests++
                val code = event.location.code
                if (code != wanted?.code) return LogBook.i("Band asked weather for a location that isn't ours")
                val now = clock().toEpochMilli()
                if (Elapsed.within(now, lastAnswered[code] ?: 0L, MIN_ANSWER_GAP_MS)) return
                lastAnswered[code] = now
                scope.launch { pushFresh() }
            }
            else -> Unit
        }
    }

    private fun tidyLocations(event: Incoming.WeatherLocations) {
        unanswered.updateAndGet { maxOf(0, it - 1) }
        val ours = wanted
        if (ours == null) {
            // As long as the band has the place, it shows the last weather it was sent, however old.
            val left = event.locations.filter { it.code.startsWith(OURS) }
            if (left.isNotEmpty()) connection.send(Weather.removeLocations(left), "remove our weather location")
            return
        }
        if (event.status == 1) {
            LogBook.i("Band keeps a single weather location")
            add(ours)
        } else {
            val others = event.locations.filter { it.code != ours.code }
            if (others.isNotEmpty()) connection.send(Weather.removeLocations(others), "remove ${others.size} other weather locations")
            if (event.locations.none { it.code == ours.code }) add(ours)
            connection.send(Weather.setLocations(listOf(ours)), "weather location order")
        }
        scope.launch { pushFresh() }
    }

    private fun add(place: WeatherLocation) {
        connection.send(Weather.addLocation(place), "weather location add")
        // The band keeps no weather for a place that wasn't on its list.
        lastPushed = null
    }

    /** Fetches if what we have is old, then sends current, daily and hourly. */
    suspend fun pushFresh(force: Boolean = false) {
        if (!settings().weatherOn) return
        val moved = follow()
        if (moved != null) {
            // The place change redoes the band setup (FeatureHub), which pushes this fetch.
            fetchLock.withLock { fetch(moved) }
            return
        }
        val snap = fetchLock.withLock { fresh().takeUnless { force } ?: fetch(settings().weatherPlace ?: return) } ?: return
        push(snap, force)
    }

    /** What we have, unless it is old or of another place. */
    private fun fresh(): WeatherSnapshot? = _snapshot.value?.takeIf { it.place == settings().weatherPlace && it.holds(MAX_AGE_MS, clock()) }

    /** Every few minutes, while the band is in reach or the page is open: does again what is due, or what failed. */
    suspend fun keepFresh() {
        if (unanswered.get() > 0 && repeats < MAX_REPEATS) {
            repeats++
            unanswered.set(0)
            askForPlaces()
        }
        if (fresh() == null) pushFresh()
    }

    /**
     * Follow mode: if the phone's last known rough position is [MOVE_KM] or more from the saved
     * place, saves the new place and returns it. A last-known fix up to 2 h old is used; older, it
     * asks for one new rough fix. While the app is closed Android only answers if location is
     * allowed all the time.
     */
    private suspend fun follow(): WeatherPlace? {
        val s = settings()
        if (!s.weatherFollow) return null
        val fix = PhoneLocation.roughFix(context, maxAgeMs = FOLLOW_FIX_AGE_MS, wait = true) ?: return null
        val old = s.weatherPlace
        if (old != null && PhoneLocation.distanceKm(old, fix) < MOVE_KM) return null
        val place = PhoneLocation.placeFor(context, fix)
        if (place == old) return null
        moves++
        LogBook.i("Weather place follows the phone: moved")
        update { if (it.weatherFollow) it.copy(weatherPlace = place) else it }
        return place
    }

    @Volatile private var lastPushed: Pair<WeatherSnapshot, Long>? = null

    private fun push(snap: WeatherSnapshot, force: Boolean) {
        val ours = wanted ?: return
        // Another place may have been chosen while this one's weather was being fetched.
        if (snap.place != settings().weatherPlace || !connection.isReady) return
        // The band's own request and our location setup both land right after login; send once.
        val now = clock().toEpochMilli()
        val last = lastPushed
        if (!force && last != null && last.first === snap && Elapsed.within(now, last.second, REPEAT_GAP_MS)) return
        lastPushed = snap to now
        val meta = WeatherMeta(OffsetDateTime.ofInstant(snap.fetchedAt, snap.offset), ours, isCurrentLocation = settings().weatherFollow)
        val ok = connection.send(Weather.current(meta, snap.current), "weather now") &&
            connection.send(Weather.daily(meta, snap.daily), "weather daily (${snap.daily.size})") &&
            connection.send(Weather.hourly(meta, snap.hourly), "weather hourly (${snap.hourly.size})")
        if (ok) pushes++
    }

    private suspend fun fetch(place: WeatherPlace): WeatherSnapshot? = withContext(io) {
        runCatching {
            val lat = "%.4f".format(java.util.Locale.ROOT, place.latitude)
            val lon = "%.4f".format(java.util.Locale.ROOT, place.longitude)
            val forecast = JSONObject(
                web(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m,surface_pressure,uv_index,is_day" +
                        "&hourly=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                        "&timezone=auto&forecast_days=7&wind_speed_unit=ms&timeformat=unixtime",
                ),
            )
            val aqi = runCatching {
                JSONObject(web("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"))
                    .getJSONObject("current").optDouble("us_aqi").takeIf { !it.isNaN() }?.roundToInt()
            }.getOrNull()
            parse(place, forecast, aqi)
        }.onSuccess {
            _failedFor.value = null
            lastError = null
            LogBook.i("Weather fetched: ${it.daily.size} days, ${it.hourly.size} hours, aqi ${it.current.aqi != null}")
        }.onFailure {
            _failedFor.value = place
            lastError = it.message ?: it.javaClass.simpleName
            LogBook.w("Weather fetch failed", it)
        }.getOrNull()?.also { _snapshot.value = it }
    }

    internal fun parse(place: WeatherPlace, json: JSONObject, aqi: Int?): WeatherSnapshot {
        val offset = ZoneOffset.ofTotalSeconds(json.optInt("utc_offset_seconds", 0))
        val cur = json.getJSONObject("current")
        val current = CurrentWeather(
            condition = Weather.conditionFromWmo(cur.getInt("weather_code")),
            temperatureC = cur.getDouble("temperature_2m").roundToInt(),
            humidityPercent = cur.optDouble("relative_humidity_2m").takeIf { !it.isNaN() }?.roundToInt(),
            windBeaufort = Weather.beaufort(cur.optDouble("wind_speed_10m", 0.0)),
            windDirectionDegrees = cur.optDouble("wind_direction_10m", 0.0).roundToInt(),
            uvIndex = cur.optDouble("uv_index", 0.0).roundToInt(),
            aqi = aqi,
            aqiLabel = Weather.aqiLabel(aqi),
            pressurePa = cur.optDouble("surface_pressure").takeIf { !it.isNaN() }?.let { (it * 100).toFloat() },
        )

        val d = json.getJSONObject("daily")
        val codes = d.getJSONArray("weather_code")
        // A gap ends the list, as the band counts days and hours from the first entry.
        val daily = (0 until codes.length()).takeWhile { i -> listOf("weather_code", "temperature_2m_max", "temperature_2m_min").none { d.getJSONArray(it).isNull(i) } }.map { i ->
            val code = Weather.conditionFromWmo(codes.getInt(i))
            DailyWeather(
                dayCondition = code,
                nightCondition = code,
                maxC = d.getJSONArray("temperature_2m_max").getDouble(i).roundToInt(),
                minC = d.getJSONArray("temperature_2m_min").getDouble(i).roundToInt(),
                sunrise = d.optJSONArray("sunrise")?.optLong(i)?.takeIf { it > 0 }?.let { OffsetDateTime.ofInstant(Instant.ofEpochSecond(it), offset) },
                sunset = d.optJSONArray("sunset")?.optLong(i)?.takeIf { it > 0 }?.let { OffsetDateTime.ofInstant(Instant.ofEpochSecond(it), offset) },
                aqi = if (i == 0) aqi else null,
                aqiLabel = if (i == 0) Weather.aqiLabel(aqi) else "Unknown",
            )
        }

        val h = json.getJSONObject("hourly")
        val times = h.getJSONArray("time")
        val thisHour = clock().atOffset(offset).toLocalDateTime().withMinute(0).withSecond(0).withNano(0).toEpochSecond(offset)
        val start = (0 until times.length()).firstOrNull { times.getLong(it) >= thisHour } ?: 0
        val hourly = (start until minOf(start + 23, times.length())).takeWhile { i -> listOf("weather_code", "temperature_2m").none { h.getJSONArray(it).isNull(i) } }.map { i ->
            HourlyWeather(
                condition = Weather.conditionFromWmo(h.getJSONArray("weather_code").getInt(i)),
                temperatureC = h.getJSONArray("temperature_2m").getDouble(i).roundToInt(),
            )
        }
        return WeatherSnapshot(place, clock(), current, daily, hourly, offset)
    }

    fun report(): List<String> = listOf(
        "Weather on: ${settings().weatherOn}, place set: ${settings().weatherPlace != null}, follow: ${settings().weatherFollow} (moves $moves), °F: ${settings().fahrenheit}; " +
            "band requests: $requests, pushes: $pushes, last fetch: ${_snapshot.value?.fetchedAt ?: "-"}, last error: ${lastError ?: "-"}",
    )

    companion object {
        private const val MIN_ANSWER_GAP_MS = 60_000L
        private const val REPEAT_GAP_MS = 30_000L
        private const val FOLLOW_FIX_AGE_MS = 2 * 3600_000L
        private const val MOVE_KM = 5f
        private const val MAX_AGE_MS = 30 * 60_000L

        /** A band that doesn't say what places it has is asked so many times more. */
        private const val MAX_REPEATS = 3

        /** Every code of ours begins like this. */
        private const val OURS = "omb:"

        /**
         * A new code per place, so changing city makes the band drop the old entry (and its name)
         * instead of keeping it under the same key.
         */
        fun codeFor(place: WeatherPlace): String =
            OURS + Integer.toHexString("%.3f,%.3f".format(java.util.Locale.ROOT, place.latitude, place.longitude).hashCode())

        /** City search for the settings screen. Returns at most 8 places. */
        suspend fun search(query: String): List<WeatherPlace> = withContext(Dispatchers.IO) {
            val q = URLEncoder.encode(query.trim(), "UTF-8")
            val json = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=8&language=${java.util.Locale.getDefault().language}&format=json"))
            val results = json.optJSONArray("results") ?: return@withContext emptyList()
            (0 until results.length()).map { i ->
                val r = results.getJSONObject(i)
                val label = listOfNotNull(r.optString("name").takeIf { it.isNotBlank() }, r.optString("admin1").takeIf { it.isNotBlank() }, r.optString("country").takeIf { it.isNotBlank() })
                    .distinct().joinToString(", ")
                WeatherPlace(label, r.getDouble("latitude"), r.getDouble("longitude"))
            }
        }

        private fun get(url: String): String {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "OpenMemeBand")
            try {
                val code = conn.responseCode
                if (code != 200) error("HTTP $code")
                return conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
