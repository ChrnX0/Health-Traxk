package club.touchtech.openmemeband.ui.cpap

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseTrouble
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.settings.openAppDetails
import club.touchtech.openmemeband.ui.settings.openSafely

/** What stands in the way of the machine. */
@get:StringRes
internal val AirSenseTrouble.title: Int
    get() = when (this) {
        AirSenseTrouble.BLUETOOTH_OFF -> R.string.bn_bluetooth_off
        AirSenseTrouble.NOT_ALLOWED -> R.string.omron_not_allowed
        AirSenseTrouble.LOCATION_OFF -> R.string.omron_location_off
        AirSenseTrouble.NO_SEARCH -> R.string.omron_no_search
        AirSenseTrouble.NOT_FOUND -> R.string.airsense_not_found
        AirSenseTrouble.HELD -> R.string.airsense_held
        AirSenseTrouble.TREATING -> R.string.airsense_treating
        AirSenseTrouble.WRONG_CODE -> R.string.airsense_wrong_code
        AirSenseTrouble.LATE_CODE -> R.string.airsense_late_code
        AirSenseTrouble.FORGOTTEN -> R.string.omron_another_key
        AirSenseTrouble.LOST -> R.string.omron_lost
        AirSenseTrouble.SILENT -> R.string.airsense_silent
        AirSenseTrouble.CLOCK -> R.string.airsense_clock
        AirSenseTrouble.OTHER_MODEL -> R.string.airsense_other_model
        AirSenseTrouble.NOT_KEPT -> R.string.airsense_not_kept
        AirSenseTrouble.NOT_STORED -> R.string.cpap_not_stored
    }

/** Why, or what the person can do about it. */
@get:StringRes
internal val AirSenseTrouble.why: Int
    get() = when (this) {
        AirSenseTrouble.BLUETOOTH_OFF -> R.string.bn_bluetooth_off_sub
        AirSenseTrouble.NOT_ALLOWED -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) R.string.omron_not_allowed_sub else R.string.omron_not_allowed_place
        AirSenseTrouble.LOCATION_OFF -> R.string.omron_location_off_sub
        AirSenseTrouble.NO_SEARCH -> R.string.omron_no_search_sub
        AirSenseTrouble.NOT_FOUND -> R.string.airsense_not_found_pairing
        AirSenseTrouble.HELD -> R.string.airsense_held_sub
        AirSenseTrouble.TREATING -> R.string.airsense_treating_sub
        AirSenseTrouble.WRONG_CODE -> R.string.airsense_wrong_code_sub
        AirSenseTrouble.LATE_CODE -> R.string.airsense_late_code_sub
        AirSenseTrouble.FORGOTTEN -> R.string.omron_another_key_sub
        AirSenseTrouble.LOST -> R.string.airsense_lost_sub
        AirSenseTrouble.SILENT -> R.string.airsense_silent_sub
        AirSenseTrouble.CLOCK -> R.string.airsense_clock_sub
        AirSenseTrouble.OTHER_MODEL -> R.string.airsense_other_model_sub
        AirSenseTrouble.NOT_KEPT -> R.string.omron_not_kept_sub
        AirSenseTrouble.NOT_STORED -> R.string.cpap_not_stored_sub
    }

/**
 * What stood in the way of the machine, with the way past it where the button that tries again doesn't lead: the settings of Android or, on the page of
 * a machine that is paired, [onPair]. It is null while the machine is being paired. [trying]: it is being tried again now.
 */
@Composable
internal fun MachineTroubleBanner(trouble: AirSenseTrouble, trying: Boolean = false, onPair: (() -> Unit)? = null) {
    val context = LocalContext.current
    val myAir = remember(context) { context.myAirApp() }
    val held = trouble == AirSenseTrouble.HELD && myAir != null
    // Paired, no app of another phone can have it any more.
    val away = trouble == AirSenseTrouble.NOT_FOUND && onPair != null
    val (action, act) = when {
        trouble.unpaired && onPair != null -> stringResource(R.string.omron_again) to onPair
        trouble == AirSenseTrouble.LOCATION_OFF -> stringResource(R.string.omron_location_open) to { context.openSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        myAir != null && (held || trouble == AirSenseTrouble.NOT_FOUND && !away) -> stringResource(R.string.airsense_open_myair) to { context.openAppDetails(myAir) }
        else -> null to {}
    }
    // Nothing is wrong with a machine that does its work.
    val treating = trouble == AirSenseTrouble.TREATING
    val mark = when {
        trying -> Indicator.SPINNER
        treating -> Indicator.CLOCK
        trouble == AirSenseTrouble.BLUETOOTH_OFF -> Indicator.BLUETOOTH
        else -> Indicator.ATTENTION
    }
    val why = if (held) R.string.airsense_held_myair else if (away) R.string.airsense_not_found_sub else trouble.why
    StatusBanner(if (treating) Tone.INFO else Tone.WARN, mark, stringResource(trouble.title), stringResource(why), action, act, under = true)
}

/** The myAir app of this phone, if it has one: that of the Americas, or that of the rest of the world. It keeps the machine with no window open. */
private fun Context.myAirApp(): String? =
    listOf("com.resmed.myair", "com.resmed.myair.eu1").firstOrNull { app -> runCatching { packageManager.getPackageInfo(app, 0) }.isSuccess }
