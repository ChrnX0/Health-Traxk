package club.touchtech.openmemeband.health

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The phone's GPS, a fix a second, for as long as a workout needs it: [PhoneGps] for one begun on the wrist, [PhoneWorkout] for
 * one begun here. Each looks after its own, so that the end of one never takes the location from the other.
 */
internal class PhoneLocation(private val context: Context, private val scope: CoroutineScope, private val onFix: (Location) -> Unit) {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val listener = LocationListener { onFix(it) }

    val on get() = this in users.value

    fun allowed() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(onFailure: () -> Unit) {
        if (on || !allowed()) return
        // Before the request runs, so a stop() that comes first still takes the listener off after it.
        users.update { it + this }
        scope.launch(Dispatchers.Main) {
            runCatching {
                val provider = LocationManager.GPS_PROVIDER
                locations.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                // A recent fix is as good as a new one, and there at once.
                locations.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < 10_000 }?.let(onFix)
            }.onFailure {
                users.update { it - this@PhoneLocation }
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

    companion object {
        /** The ones that have the location on: while there is any, the app's service has to say so. */
        val users = MutableStateFlow(emptySet<PhoneLocation>())
    }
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
