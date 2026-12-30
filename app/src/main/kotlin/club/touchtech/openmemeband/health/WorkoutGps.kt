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
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The phone's GPS, a fix a second, for as long as a workout needs it: [PhoneGps] for one begun on the wrist, [PhoneWorkout] for
 * one begun here. Each looks after its own, so that the end of one never takes the location from the other. [HomeWalk] is no workout and has
 * [users] of its own.
 */
internal class WorkoutGps(
    private val context: Context,
    private val scope: CoroutineScope,
    private val users: MutableStateFlow<Set<WorkoutGps>> = WorkoutGps.users,
    private val onFix: (Location) -> Unit,
) {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val listener = LocationListener(::got)

    /** When the last place came since it was turned on, and how good the signal was there. */
    @Volatile private var last: Pair<Long, Int>? = null

    val on get() = this in users.value

    fun allowed() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(onFailure: () -> Unit) {
        if (on || !allowed()) return
        last = null
        // Before the request runs, so a stop() that comes first still takes the listener off after it.
        users.update { it + this }
        scope.launch(Dispatchers.Main) {
            runCatching {
                val provider = LocationManager.GPS_PROVIDER
                locations.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                // A recent fix is as good as a new one, and there at once.
                locations.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < RECENT_MS }?.let(::got)
            }.onFailure {
                users.update { it - this@WorkoutGps }
                LogBook.w("Workout: location updates failed", it)
                onFailure()
            }
        }
    }

    /** Returns whether it was on. */
    fun stop(): Boolean {
        if (!on) return false
        scope.launch(Dispatchers.Main) { runCatching { locations.removeUpdates(listener) } }
        users.update { it - this }
        return true
    }

    private fun got(place: Location) {
        last = SystemClock.elapsedRealtime() to place.signal()
        onFix(place)
    }

    /**
     * How good the phone's signal is by now, for the bars on the wrist. Unknown while it is off or has found no place yet: the wrist then
     * goes on searching. The least when no place has come for a while.
     */
    fun signal(): Int {
        val (at, level) = last?.takeIf { on } ?: return LiveWorkout.ACCURACY_UNKNOWN
        return if (SystemClock.elapsedRealtime() - at <= RECENT_MS) level else LiveWorkout.ACCURACY_LOW
    }

    companion object {
        /** A phone that knows its place says so every second. */
        private const val RECENT_MS = 10_000L

        /** The workouts that have the location on: while there is any, the app's service has to say so. */
        val users = MutableStateFlow(emptySet<WorkoutGps>())
    }
}

/** How good the signal was at this place, on the scale of the band's messages. */
internal fun Location.signal(): Int = when {
    hasAccuracy() && accuracy <= 20 -> LiveWorkout.ACCURACY_HIGH
    hasAccuracy() && accuracy <= 50 -> LiveWorkout.ACCURACY_MEDIUM
    else -> LiveWorkout.ACCURACY_LOW
}

internal fun Location.toFix() = PhoneFix(
    time = time / 1000,
    lat = latitude,
    lon = longitude,
    altitudeM = altitude.takeIf { hasAltitude() },
    speedMs = speed.takeIf { hasSpeed() },
    bearing = bearing.takeIf { hasBearing() },
    accuracyM = accuracy.takeIf { hasAccuracy() },
    verticalAccuracyM = verticalAccuracyMeters.takeIf { hasVerticalAccuracy() },
)
