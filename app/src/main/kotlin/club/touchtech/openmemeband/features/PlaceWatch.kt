package club.touchtech.openmemeband.features

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Looper
import androidx.core.location.LocationListenerCompat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.discovery.StayPoints

/** Has Android say every some minutes where the phone is, by the networks around it and not by its GPS, which would cost battery. */
internal class PlaceWatch(private val context: Context, private val found: (StayPoints.Fix) -> Unit) {
    private val locations = context.getSystemService(LocationManager::class.java)

    private val listener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) {
            if (location.hasAccuracy()) found(StayPoints.Fix(location.time / 1000, location.latitude, location.longitude, location.accuracy.toDouble()))
        }
    }

    var on = false
        private set

    /** Looks from now on if it is [wanted] and [allowed]. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun look(wanted: Boolean) {
        val may = wanted && allowed(context)
        if (may == on) return
        runCatching { if (may) ask() else locations.removeUpdates(listener) }
            .onSuccess { on = may }
            .onFailure { LogBook.w("Couldn't look where the phone stops", it) }
    }

    @SuppressLint("MissingPermission")
    private fun ask() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            locations.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, EVERY_MS, 0f, listener, Looper.getMainLooper())
            return
        }
        val all = locations.allProviders
        val by = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { it in all } ?: LocationManager.PASSIVE_PROVIDER
        val how = LocationRequest.Builder(EVERY_MS).setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY).setMinUpdateIntervalMillis(EVERY_MS / 2).setMaxUpdateDelayMillis(TOGETHER_MS)
        locations.requestLocationUpdates(by, how.build(), context.mainExecutor, listener)
    }

    companion object {
        /** A stop is one of 20 minutes ([StayPoints.LEAST_S]): twice in that time is enough to know of it. */
        private const val EVERY_MS = 10 * 60_000L

        /** Android may keep some and hand them over together, so that the phone wakes up less. */
        private const val TOGETHER_MS = 30 * 60_000L

        /** One place isn't told from the next by an approximate location, and with the app closed there is one only if that is allowed too. */
        fun allowed(context: Context): Boolean =
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION).all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }
}
