package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.CurrentWeather
import club.touchtech.openmemeband.protocol.features.DailyWeather
import club.touchtech.openmemeband.protocol.features.HourlyWeather
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.protocol.features.WeatherMeta
import club.touchtech.openmemeband.protocol.rules.Elapsed
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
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

/**
 * Out of [last], what a screen may show as the weather of [now] in [place], the main city if it isn't told: none of hours ago.
 * [now] is when the screen last read the clock, and the weather may have come since.
 */
internal fun FeatureState.weatherNow(last: Map<WeatherPlace, WeatherSnapshot>, now: Instant, place: WeatherPlace? = weatherPlace): WeatherSnapshot? =
    last[place]?.takeIf { weatherOn && it.holds(SHOWN_MS, maxOf(now, minOf(it.fetchedAt, now.plusMillis(SCREEN_CLOCK_MS)))) }

/** Whether the last request for the weather of [place], the main city if it isn't told, was in vain ([WeatherFeed.failedFor]). */
internal fun FeatureState.weatherFailed(failedFor: Set<WeatherPlace>, place: WeatherPlace? = weatherPlace): Boolean = weatherOn && place in failedFor

private const val SHOWN_MS = 60 * 60_000L

/** The screens read the clock this often. */
private const val SCREEN_CLOCK_MS = 15_000L

/**
 * Weather for the band, from Open-Meteo (free, no key): forecast, current conditions and AQI of each of [citiesOnBand].
 * In follow mode the main city is wherever the phone was last found (see [follow]).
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
    /** The band has listed several cities of ours. */
    proved: () -> Unit = {},
) {
    private val _snapshots = MutableStateFlow<Map<WeatherPlace, WeatherSnapshot>>(emptyMap())

    /** The last weather that came for each city, however old. */
    val snapshots: StateFlow<Map<WeatherPlace, WeatherSnapshot>> = _snapshots.asStateFlow()

    private val _failedFor = MutableStateFlow<Set<WeatherPlace>>(emptySet())

    /** The cities whose weather was last asked for in vain. */
    val failedFor: StateFlow<Set<WeatherPlace>> = _failedFor.asStateFlow()
    @Volatile private var failedAt = 0L
    @Volatile private var lastError: String? = null

    private val fetchLock = Mutex()
    private var pushes = 0
    private var requests = 0
    private var moves = 0

    private val cities = BandCities(connection, { settings().citiesOnBand().map { it.onBand } }, { clock().toEpochMilli() }, proved)

    /** Codes of the cities that the band didn't keep. */
    val missing: StateFlow<Set<String>> get() = cities.missing

    /** Last time a band request made us push, per code; a safety net against request/push loops. */
    private val lastAnswered = ConcurrentHashMap<String, Long>()

    /** What went to the band on this connection and is still there, per code, and when it went. */
    private val sent = ConcurrentHashMap<String, Pair<WeatherSnapshot, Long>>()

    /**
     * After login, and once the switch, the cities or the units change: units, then the band's own list of cities (answered in
     * [onBand]). With the weather off the list is asked for too, as the band may have our cities on it.
     */
    fun onReady() {
        tellUnits()
        cities.onReady()
    }

    private fun tellUnits() {
        val s = settings()
        if (s.citiesOnBand().isNotEmpty()) connection.send(Weather.setPrefs(s.fahrenheit), "weather units")
    }

    /** What was on its way may never have got there. */
    fun onDisconnected() {
        cities.onDisconnected()
        lastAnswered.clear()
        sent.clear()
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.WeatherLocations -> onList(event)
            is Incoming.WeatherRequest -> onRequest(event.location.code)
            else -> Unit
        }
    }

    /** Never while [push] sends: weather that went out between a look at the list and the new list would count as sent, and be lost. */
    @Synchronized
    private fun onList(list: Incoming.WeatherLocations) {
        if (!cities.answered()) return
        // The band has no place of its own for the weather of a city that isn't on its list.
        sent.keys.retainAll(list.locations.mapTo(HashSet()) { it.code })
        cities.compare(list)
        scope.launch { pushFresh() }
    }

    /** The band asks for each city on its list as it connects, and every 15 minutes from then on. */
    private fun onRequest(code: String) {
        requests++
        if (settings().citiesOnBand().none { it.onBand.code == code }) return LogBook.i("Band asked weather for a location that isn't ours")
        val now = clock().toEpochMilli()
        if (Elapsed.within(now, lastAnswered[code] ?: 0L, MIN_ANSWER_GAP_MS)) return
        lastAnswered[code] = now
        scope.launch { pushFresh(asked = code) }
    }

    /** Fetches what is old, then sends the band what it hasn't got: everything with [force], and that of one city if it [asked] for it. */
    suspend fun pushFresh(force: Boolean = false, asked: String? = null) {
        val now = settings()
        if (!now.weatherOn) return
        val moved = if (asked == null || asked == now.citiesOnBand().firstOrNull()?.onBand?.code) follow() else null
        if (moved != null) {
            // The place change redoes the band setup (FeatureHub), which pushes this fetch.
            fetchLock.withLock { fetch(listOf(moved)) }
            return
        }
        fetchLock.withLock {
            val due = settings().citiesOnBand().map { it.place }.filter { force || fresh(it) == null && !failedJustNow(it) }
            if (due.isNotEmpty()) fetch(due)
        }
        push(force, asked)
    }

    /** The band asks for every city in one go. What failed for the first isn't tried again for each of the others. */
    private fun failedJustNow(place: WeatherPlace) = place in _failedFor.value && Elapsed.within(clock().toEpochMilli(), failedAt, RETRY_GAP_MS)

    /** What we have of [place], unless it is old. */
    private fun fresh(place: WeatherPlace): WeatherSnapshot? = _snapshots.value[place]?.takeIf { it.holds(MAX_AGE_MS, clock()) }

    /** Every few minutes, while the band is in reach or the page is open: does again what is due, or what failed. */
    suspend fun keepFresh() {
        if (cities.askAgain()) tellUnits()
        failedAt = 0
        val wanted = settings().citiesOnBand()
        if (wanted.isEmpty() || wanted.any { fresh(it.place) == null }) pushFresh()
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

    /** Goes by the cities of now: others may have been chosen while the weather was being fetched. */
    @Synchronized
    private fun push(force: Boolean, asked: String?) {
        val s = settings()
        for ((place, city) in s.citiesOnBand()) {
            if (!connection.isReady) return
            if (asked != null && asked != city.code || city.code in missing.value) continue
            val snap = fresh(place) ?: continue
            val now = clock().toEpochMilli()
            // The band's own request and our setup both land right after login; send once.
            val again = sent[city.code]?.takeIf { it.first === snap }?.let { asked == null || Elapsed.within(now, it.second, REPEAT_GAP_MS) } ?: false
            if (again && !force) continue
            sent[city.code] = snap to now
            val meta = WeatherMeta(OffsetDateTime.ofInstant(snap.fetchedAt, snap.offset), city, isCurrentLocation = s.weatherFollow && place == s.weatherPlace)
            val ok = connection.send(Weather.current(meta, snap.current), "weather now") &&
                connection.send(Weather.daily(meta, snap.daily), "weather daily (${snap.daily.size})") &&
                connection.send(Weather.hourly(meta, snap.hourly), "weather hourly (${snap.hourly.size})")
            if (ok) pushes++
        }
    }

    /** One request for all [places]. One whose answer makes no sense doesn't keep the others from theirs. */
    private suspend fun fetch(places: List<WeatherPlace>) = withContext(io) {
        val lat = places.joinToString(",") { "%.4f".format(Locale.ROOT, it.latitude) }
        val lon = places.joinToString(",") { "%.4f".format(Locale.ROOT, it.longitude) }
        val forecasts = runCatching {
            answers(
                web(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m,pressure_msl,uv_index,is_day" +
                        "&hourly=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                        "&timezone=auto&forecast_days=7&wind_speed_unit=ms&timeformat=unixtime",
                ),
            )
        }
        val air = if (forecasts.isFailure) null else runCatching { answers(web("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi")) }.getOrNull()
        val came = places.mapIndexed { i, place ->
            place to runCatching {
                val aqi = air?.getOrNull(i)?.optJSONObject("current")?.optDouble("us_aqi")?.takeIf { !it.isNaN() }?.roundToInt()
                parse(place, forecasts.getOrThrow()[i], aqi)
            }
        }.toMap()
        val wanted = settings().citiesOnBand().map { it.place }.toSet()
        _snapshots.update { had -> (had + came.mapNotNull { (place, snap) -> snap.getOrNull()?.let { place to it } }).filter { (place, snap) -> place in wanted || snap.holds(MAX_AGE_MS, clock()) } }
        val failed = came.filterValues { it.isFailure }
        _failedFor.update { had -> had.intersect(wanted) - came.keys + failed.keys }
        if (failed.isNotEmpty()) failedAt = clock().toEpochMilli()
        val error = failed.values.firstOrNull()?.exceptionOrNull()
        lastError = error?.let { it.message ?: it.javaClass.simpleName }
        if (error != null) LogBook.w("Weather fetch failed for ${failed.size} of ${places.size} places", error) else LogBook.i("Weather fetched for ${places.size} places")
    }

    /** One place's answer comes alone, those of several in a list, in the order they were asked for. */
    private fun answers(text: String): List<JSONObject> =
        if (text.trimStart().startsWith('[')) JSONArray(text).let { list -> List(list.length(), list::getJSONObject) } else listOf(JSONObject(text))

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
            pressurePa = cur.optDouble("pressure_msl").takeIf { !it.isNaN() }?.let { (it * 100).toFloat() },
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

    /** City search for the settings screen. Returns at most 8 places. */
    suspend fun search(query: String): List<WeatherPlace> = withContext(io) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val json = JSONObject(web("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=8&language=${Locale.getDefault().language}&format=json"))
        val results = json.optJSONArray("results") ?: return@withContext emptyList()
        (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            val label = listOfNotNull(r.optString("name").takeIf { it.isNotBlank() }, r.optString("admin1").takeIf { it.isNotBlank() }, r.optString("country").takeIf { it.isNotBlank() })
                .distinct().joinToString(", ")
            WeatherPlace(label, r.getDouble("latitude"), r.getDouble("longitude"))
        }
    }

    fun report(): List<String> = listOf(
        "Weather on: ${settings().weatherOn}, place set: ${settings().weatherPlace != null}, follow: ${settings().weatherFollow} (moves $moves), " +
            "cities on the band: ${settings().citiesOnBand().size} (not kept: ${missing.value.size}), °F: ${settings().fahrenheit}; " +
            "band requests: $requests, pushes: $pushes, last fetch: ${_snapshots.value.values.maxOfOrNull { it.fetchedAt } ?: "-"}, last error: ${lastError ?: "-"}",
    )

    companion object {
        private const val MIN_ANSWER_GAP_MS = 60_000L
        private const val REPEAT_GAP_MS = 30_000L
        private const val RETRY_GAP_MS = 60_000L
        private const val FOLLOW_FIX_AGE_MS = 2 * 3600_000L
        private const val MOVE_KM = 5f
        private const val MAX_AGE_MS = 30 * 60_000L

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
