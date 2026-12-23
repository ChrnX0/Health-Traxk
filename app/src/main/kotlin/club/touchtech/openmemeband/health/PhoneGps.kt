package club.touchtech.openmemeband.health

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.GpsLoan
import club.touchtech.openmemeband.protocol.activity.LiveSession
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Lends the phone's GPS to an outdoor workout started on the band (the Band 10 has none):
 * answer the band's 8/30, stream a fix a second with 8/48 until the band reports the end, then sync
 * the workout files. Points are also kept on the phone as a fallback route.
 * See docs/protocol/spec-activity-sleep-workouts.md §7.
 */
class PhoneGps(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Where each heart-rate zone of a sport starts; null while unknown. */
    private val zones: (sport: Int) -> List<Int>? = { null },
    private val onFinished: () -> Unit,
) {
    data class State(
        /** Lending the phone's location. */
        val active: Boolean = false,
        /** A workout is going on, with or without the phone's location. */
        val running: Boolean = false,
        /** When it started, on the phone's own clock ([SystemClock.elapsedRealtime]) and moved on by each pause; null if unknown. */
        val startedAt: Long? = null,
        /** Set while it is paused. */
        val pausedAt: Long? = null,
        val sport: Int? = null,
        val fixes: Int = 0,
        val heartRate: Int? = null,
        val kcal: Int? = null,
        val distanceM: Int? = null,
        val note: String? = null,
        /** What the app works out while it runs; null before the band's first numbers. */
        val session: LiveSession.Snapshot? = null,
    )

    private val prefs = context.getSharedPreferences("phone_gps", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val enabled: Boolean get() = prefs.getBoolean("enabled", true)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("enabled", on).apply()
        if (!on) {
            loan.clear()
            stop("turned off")
        }
    }

    private val locations = context.getSystemService(LocationManager::class.java)
    private var listening = false
    private var replied = false
    private val loan = GpsLoan()
    private var version = 2
    private var lastStats = 0L
    private var lastFixTime = 0L
    private var replyTimer: Job? = null
    private var watchdog: Job? = null
    private var quietWatch: Job? = null

    /** When the link dropped mid-workout; its stats after that mean it still runs. */
    private var cutAt: Long? = null
    private var session = LiveSession(null)

    /** The numbers of the 8/50 fields the last workout brought that nobody has confirmed. */
    private var unknownFields: Set<Int> = emptySet()
    private var opens = 0
    private var sessions = 0

    private val listener = LocationListener { onFix(it) }

    fun start() = Unit

    fun onDisconnected() {
        if (_state.value.active) loan.cut(answered = replied)
        stop("band disconnected")
        if (_state.value.running) cutAt = SystemClock.elapsedRealtime()
        ended()
    }

    fun onBand(event: Incoming) {
        if (event !is Incoming.Workout) return
        when (val m = event.message) {
            is WorkoutMessage.Open -> onOpen(m)
            is WorkoutMessage.Status -> onStatus(m)
            is WorkoutMessage.Stats -> {
                lastStats = SystemClock.elapsedRealtime()
                val sure = cutAt?.let { at -> lastStats - at < SAME_WORKOUT_MS }
                if (sure == false) newSession(_state.value.sport)
                // A pause may have ended unheard while the band was out of reach.
                if (sure == true) session.resume()
                session.add(lastStats, m)
                unknownFields += m.raw.fields
                _state.update {
                    it.copy(
                        heartRate = m.heartRate ?: it.heartRate, distanceM = m.distanceM ?: it.distanceM, kcal = m.calories ?: it.kcal,
                        session = session.snapshot(),
                    )
                }
                if (sure != null) {
                    // After a long gap it may be another workout, and a pause may have ended unheard: how long it has run is then not known.
                    cutAt = null
                    _state.update { s -> s.copy(running = true, startedAt = s.startedAt.takeIf { sure && s.pausedAt == null }, pausedAt = null) }
                    watchQuiet()
                }
                // Reconnected mid-workout: the band won't ask again, so pick the stream back up.
                if (!_state.value.active && enabled && canLocate()) loan.resume()?.let(::resume)
            }
        }
    }

    private fun canLocate() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The state for a workout of [sport]; the band repeats 8/30, which must not start the time again. */
    private fun started(sport: Int, active: Boolean, note: String?): State {
        val now = _state.value
        cutAt = null
        watchQuiet()
        val same = now.running && now.sport == sport
        if (!same) newSession(sport)
        return State(
            active = active, running = true, sport = sport, note = note,
            startedAt = if (same) now.startedAt else SystemClock.elapsedRealtime(),
            pausedAt = now.pausedAt.takeIf { same },
            heartRate = now.heartRate.takeIf { same }, distanceM = now.distanceM.takeIf { same }, kcal = now.kcal.takeIf { same },
            session = now.session.takeIf { same },
        )
    }

    private fun newSession(sport: Int?) {
        session = LiveSession(zones(sport ?: SportZones.ALL_SPORTS))
        unknownFields = emptySet()
    }

    private fun ended() {
        quietWatch?.cancel()
        _state.update { it.copy(running = false) }
    }

    /** Without the phone's location nothing else notices a workout whose end never arrives. */
    private fun watchQuiet() {
        quietWatch?.cancel()
        val since = SystemClock.elapsedRealtime()
        quietWatch = scope.launch {
            while (true) {
                delay(10_000)
                val s = _state.value
                if (s.active || s.pausedAt != null) continue
                val now = SystemClock.elapsedRealtime()
                if (if (lastStats >= since) now - lastStats > STATS_TIMEOUT_MS else now - since > NO_STATS_TIMEOUT_MS) {
                    _state.update { it.copy(running = false) }
                    break
                }
            }
        }
    }

    private fun onOpen(m: WorkoutMessage.Open) {
        opens++
        loan.clear()
        version = LiveWorkout.pickVersion(m.versions)
        LogBook.i("Workout: band asks for GPS (sport ${m.sport}, versions ${m.versions})")
        if (!Sports.wantsGps(m.sport)) {
            // The band asks at the start of every workout. Say yes but lend no
            // location to an indoor or strength workout, so it never gets a route.
            stop("another workout started")
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_LOW), "workout GPS not needed (sport ${m.sport})")
            _state.value = started(m.sport, active = false, note = null)
            return
        }
        if (!enabled || !canLocate()) {
            val why = if (!enabled) "phone GPS is off" else "no location permission"
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_NO_PERMISSION, version, LiveWorkout.ACCURACY_UNKNOWN), "workout GPS refused ($why)")
            _state.value = started(m.sport, active = false, note = "Band asked for GPS, but $why")
            return
        }
        if (_state.value.active && replied) {
            // The band repeats 8/30 until it hears back; answer again.
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_HIGH), "workout GPS ok (again)")
            return
        }
        replied = false
        _state.value = started(m.sport, active = true, note = "Waiting for a GPS fix")
        sessions++
        startListening()
        // Newer firmware stops repeating 8/30 quickly: say yes after a few seconds even without a fix.
        replyTimer?.cancel()
        replyTimer = scope.launch {
            delay(REPLY_WITHOUT_FIX_MS)
            if (!replied && _state.value.active) reply("no fix yet")
        }
        startWatchdog()
    }

    private fun reply(why: String) {
        replied = true
        connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_HIGH), "workout GPS ok ($why)")
    }

    private fun onStatus(m: WorkoutMessage.Status) {
        LogBook.i("Workout: status ${m.status} (sport ${m.sport}, ${m.fileIds.size} files)")
        when (m.status) {
            0 -> {
                if (!_state.value.running) _state.value = started(m.sport ?: 0, _state.value.active, null)
                newSession(_state.value.sport)
                _state.update { it.copy(note = "Workout running", startedAt = SystemClock.elapsedRealtime(), pausedAt = null, session = null) }
            }
            1 -> {
                session.pause()
                _state.update { it.copy(note = "Paused", pausedAt = it.pausedAt ?: SystemClock.elapsedRealtime()) }
            }
            2 -> {
                session.resume()
                val now = SystemClock.elapsedRealtime()
                // The band says nothing while paused; it gets the usual time to speak up again.
                lastStats = now
                // The time paused is left out of how long it has run.
                _state.update { it.copy(note = "Running", startedAt = it.startedAt?.plus(now - (it.pausedAt ?: now)), pausedAt = null) }
            }
            3 -> {
                loan.clear()
                stop("workout finished")
                cutAt = null
                ended()
                LogBook.i(liveFields())
                scope.launch {
                    delay(FILES_READY_DELAY_MS)
                    onFinished()
                }
            }
        }
    }

    private fun resume(answered: Boolean) {
        replied = answered
        LogBook.i("Workout: stats without a GPS session; resuming location")
        _state.update { it.copy(active = true, note = "Resumed after reconnect") }
        startListening()
        startWatchdog()
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        lastStats = SystemClock.elapsedRealtime()
        watchdog = scope.launch {
            while (true) {
                delay(10_000)
                // Paused, the band can go quiet without the workout being over; only a very long pause is a lost end.
                val limit = if (_state.value.pausedAt != null) PAUSE_TIMEOUT_MS else STATS_TIMEOUT_MS
                if (SystemClock.elapsedRealtime() - lastStats > limit) {
                    stop("no workout stats for a minute")
                    ended()
                    onFinished()
                    break
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startListening() {
        if (listening || !canLocate()) return
        sharing.value = true
        // Set before the request runs, so a stop() that comes first still takes the listener off after it.
        listening = true
        scope.launch(Dispatchers.Main) {
            runCatching {
                val provider = LocationManager.GPS_PROVIDER
                locations.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                // A recent fix lets the band start right away.
                locations.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < 10_000 }?.let(::onFix)
            }.onFailure {
                listening = false
                LogBook.w("Workout: location updates failed", it)
                _state.update { s -> s.copy(note = "Location unavailable") }
            }
        }
    }

    private fun stop(why: String) {
        replyTimer?.cancel()
        watchdog?.cancel()
        if (listening) {
            scope.launch(Dispatchers.Main) { runCatching { locations.removeUpdates(listener) } }
            listening = false
            LogBook.i("Workout: GPS stopped ($why), ${_state.value.fixes} fixes sent")
        }
        sharing.value = false
        replied = false
        if (_state.value.active) _state.update { it.copy(active = false, note = "Stopped: $why") }
    }

    private fun onFix(location: Location) {
        if (!_state.value.active) return
        val t = location.time / 1000
        if (t == lastFixTime) return
        lastFixTime = t
        if (!replied) reply("first fix")
        val fix = PhoneFix(
            time = t,
            lat = location.latitude,
            lon = location.longitude,
            altitudeM = location.altitude.takeIf { location.hasAltitude() },
            speedMs = location.speed.takeIf { location.hasSpeed() },
            bearing = location.bearing.takeIf { location.hasBearing() },
            accuracyM = location.accuracy.takeIf { location.hasAccuracy() },
            verticalAccuracyM = location.verticalAccuracyMeters.takeIf { location.hasVerticalAccuracy() },
        )
        val level = when {
            !location.hasAccuracy() -> LiveWorkout.ACCURACY_UNKNOWN
            location.accuracy <= 20 -> LiveWorkout.ACCURACY_HIGH
            location.accuracy <= 50 -> LiveWorkout.ACCURACY_MEDIUM
            else -> LiveWorkout.ACCURACY_LOW
        }
        // No position or log line: only the count.
        connection.send(LiveWorkout.location(fix, level), "workout location", quiet = true)
        _state.update { it.copy(fixes = it.fixes + 1, note = "Sharing location") }
        scope.launch(io) {
            store.putRoute(0, listOf(HealthStore.Point(t, fix.lat, fix.lon, fix.altitudeM, fix.accuracyM?.toDouble())), source = 1)
        }
    }

    fun report(): List<String> = listOf(
        "Phone GPS: ${if (enabled) "on" else "off"}, permission ${canLocate()}, band asked $opens times, sessions $sessions, " +
            "fixes sent ${_state.value.fixes}, ${_state.value.note ?: "idle"}",
        liveFields(),
    )

    /** Which unconfirmed 8/50 fields came, and in what unit each fits what distance and steps say. Never their values. */
    private fun liveFields(): String = "Live workout fields beyond 1-4: ${unknownFields.sorted().ifEmpty { "none" }}" +
        LiveSession.Field.entries.map { it to session.check(it) }.filter { (_, check) -> check.compared > 0 }
            .joinToString("") { (field, check) -> "; ${field.name.lowercase()} ${check.unit ?: "no unit fits"} (${check.matched} of ${check.compared})" }

    companion object {
        private const val REPLY_WITHOUT_FIX_MS = 4_000L
        private const val STATS_TIMEOUT_MS = 60_000L

        /** A workout that never sends stats is taken as over after this long. */
        private const val NO_STATS_TIMEOUT_MS = 4 * 3_600_000L

        /** A pause this long means the end was missed; the location must not stay on for nothing. */
        private const val PAUSE_TIMEOUT_MS = 2 * 3_600_000L
        private const val SAME_WORKOUT_MS = 10 * 60_000L
        private const val FILES_READY_DELAY_MS = 5_000L

        /** True while a workout borrows the phone's location; the service adds the location type then. */
        val sharing = MutableStateFlow(false)
    }
}
