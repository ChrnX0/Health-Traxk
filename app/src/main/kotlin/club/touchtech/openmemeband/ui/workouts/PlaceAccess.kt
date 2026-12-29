package club.touchtech.openmemeband.ui.workouts

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.ui.settings.NOBODY_ANSWERS_MS
import club.touchtech.openmemeband.ui.settings.hasPermission
import club.touchtech.openmemeband.ui.settings.openAppDetails
import club.touchtech.openmemeband.ui.settings.openSafely
import club.touchtech.openmemeband.ui.settings.rememberSettingsResumeTick

/** Whether the phone may tell the app where it is, and what changes that. */
internal class PlaceAccess(
    /** Allowed, and not only [roughly][rough]. */
    val exact: Boolean,
    val rough: Boolean,
    /** Whether the phone's location is on at all. */
    val on: Boolean,
    /** Asks for the exact one. Where that was refused for good, it leads to Android's settings. */
    val ask: () -> Unit,
    /** Leads to where the phone's location is turned on. */
    val turnOn: () -> Unit,
)

@Composable
internal fun rememberPlaceAccess(): PlaceAccess {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    var askedAt by rememberSaveable { mutableLongStateOf(0) }
    val asking = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { given ->
        // Refused for good before, Android asks nothing and says no at once: only its settings can change that. Touched twice, the
        // second question comes back at once too, but empty.
        if (given[Manifest.permission.ACCESS_FINE_LOCATION] == false && SystemClock.elapsedRealtime() - askedAt < NOBODY_ANSWERS_MS) context.openAppDetails()
    }
    return PlaceAccess(
        exact = remember(tick) { context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) },
        rough = remember(tick) { context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) },
        on = phoneLocationOn(),
        ask = {
            askedAt = SystemClock.elapsedRealtime()
            asking.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        },
        turnOn = { context.openSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
    )
}

/** Whether the phone's location is on at all. It can be turned on or off from the shade, with this screen in sight. */
@Composable
private fun phoneLocationOn(): Boolean {
    val context = LocalContext.current
    return produceState(true, context) {
        val locations = context.getSystemService(LocationManager::class.java)
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                value = locations.isLocationEnabled
            }
        }
        ContextCompat.registerReceiver(context, changes, IntentFilter(LocationManager.MODE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        value = locations.isLocationEnabled
        awaitDispose { context.unregisterReceiver(changes) }
    }.value
}
