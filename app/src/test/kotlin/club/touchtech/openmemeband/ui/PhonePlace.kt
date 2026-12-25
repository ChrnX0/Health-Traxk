package club.touchtech.openmemeband.ui

import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** The GPS finds the phone, [metres] north of a made-up place, a moment after the last time. */
internal fun Application.found(metres: Int = 0, accuracy: Float = 5f) {
    ShadowSystemClock.advanceBy(Duration.ofMillis(1_100))
    val place = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = -23.5 + metres / 111_195.0
        longitude = -46.6
        this.accuracy = accuracy
        time = System.currentTimeMillis() + SystemClock.elapsedRealtime()
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
    }
    shadowOf(getSystemService(LocationManager::class.java)).simulateLocation(place)
}
