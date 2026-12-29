package club.touchtech.openmemeband.ui.movers

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.features.PlaceWatch
import club.touchtech.openmemeband.ui.alerts.Access
import club.touchtech.openmemeband.ui.alerts.RestrictedNote
import club.touchtech.openmemeband.ui.alerts.granted
import club.touchtech.openmemeband.ui.alerts.openAppInfo
import club.touchtech.openmemeband.ui.alerts.openListenerSettings
import club.touchtech.openmemeband.ui.alerts.openUsageSettings
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PermissionSheetContent
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.settings.NOBODY_ANSWERS_MS

/** What Android has to allow before anything is known of this source. */
internal val MomentSource.access: Access
    get() = when (this) {
        MomentSource.CALENDAR -> Access.CALENDAR
        MomentSource.CALLS -> Access.CALL_LOG
        MomentSource.MESSAGES, MomentSource.MUSIC -> Access.NOTIFICATIONS
        MomentSource.APPS -> Access.APPS_USED
        MomentSource.PLACES -> Access.PLACES
    }

/** What a source needs from Android, in words of ours before Android's own. */
private enum class Asked(
    @StringRes val eyebrow: Int,
    @StringRes val title: Int,
    @StringRes val body: Int,
    val reasons: List<Int>,
    @StringRes val privacy: Int,
    @StringRes val allow: Int,
    /** Given in Android's settings, and there only once its restricted settings are allowed to an app that didn't come from a store. */
    val inSettings: Boolean = false,
) {
    CALENDAR(
        R.string.movers_ask_calendar_for, R.string.movers_ask_calendar_title, R.string.movers_ask_calendar_body,
        listOf(R.string.movers_ask_calendar_why1, R.string.movers_ask_calendar_why2), R.string.movers_ask_calendar_privacy, R.string.alerts_allow,
    ),
    CALLS(
        R.string.movers_ask_calls_for, R.string.movers_ask_calls_title, R.string.movers_ask_calls_body,
        listOf(R.string.movers_ask_calls_why1, R.string.movers_ask_calls_why2), R.string.movers_ask_calls_privacy, R.string.alerts_allow,
    ),
    NOTICES(
        R.string.movers_ask_notices_for, R.string.alerts_perm_na_title, R.string.movers_ask_notices_body,
        listOf(R.string.movers_ask_notices_why1, R.string.movers_ask_notices_why2, R.string.movers_ask_notices_why3), R.string.movers_ask_notices_privacy,
        R.string.alerts_perm_open_settings, inSettings = true,
    ),
    APPS(
        R.string.movers_ask_apps_for, R.string.movers_ask_apps_title, R.string.movers_ask_apps_body,
        listOf(R.string.movers_ask_apps_why1, R.string.movers_ask_apps_why2), R.string.movers_ask_apps_privacy, R.string.alerts_perm_open_settings, inSettings = true,
    ),
    PLACES(
        R.string.movers_ask_places_for, R.string.movers_ask_places_title, R.string.movers_ask_places_body,
        listOf(R.string.movers_ask_places_why1, R.string.movers_ask_places_why2), R.string.movers_ask_places_privacy, R.string.alerts_allow,
    ),

    /** Android has this question only for whom the one before is answered. */
    PLACES_ALWAYS(
        R.string.movers_ask_places_for, R.string.movers_ask_always_title, R.string.movers_ask_always_body,
        listOf(R.string.movers_ask_always_why1, R.string.movers_ask_always_why2), R.string.movers_ask_places_privacy, R.string.bandsettings_perm_bg_allow,
    ),
}

/** What Android is asked for at once, with the one that the source can't do without first. */
private val Asked.permissions: Array<String>
    get() = when (this) {
        Asked.CALENDAR -> arrayOf(Manifest.permission.READ_CALENDAR)
        // Without the contacts, a call only has the name that the phone wrote down with it.
        Asked.CALLS -> arrayOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        // Android 12 has no answer for the first one alone.
        Asked.PLACES -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        Asked.PLACES_ALWAYS -> arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        Asked.NOTICES, Asked.APPS -> emptyArray()
    }

/**
 * Asks for what a source needs: [asking] is the one, and [ask] opens the sheet of another, or of none. It stands on its page also while there is nothing to
 * ask, for Android's answer may come to a page made anew, after the phone was turned.
 */
@Composable
internal fun MomentAccessSheet(asking: MomentSource?, ask: (MomentSource?) -> Unit) {
    val context = LocalContext.current
    var askedAt by rememberSaveable { mutableLongStateOf(0) }
    val question = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        val needed = Asked.entries.mapNotNull { it.permissions.firstOrNull() }.firstOrNull { it in answers }
        when {
            // Nobody answered: the question was put away with the page.
            needed == null -> Unit
            // Refused for good before, Android asks nothing and says no at once: only its settings can change that.
            answers[needed] == false -> if (SystemClock.elapsedRealtime() - askedAt < NOBODY_ANSWERS_MS) context.openAppInfo()
            needed == Manifest.permission.ACCESS_FINE_LOCATION && !PlaceWatch.allowed(context) -> ask(MomentSource.PLACES)
        }
    }
    val asked = when (asking) {
        null -> return
        MomentSource.CALENDAR -> Asked.CALENDAR
        MomentSource.CALLS -> Asked.CALLS
        MomentSource.MESSAGES, MomentSource.MUSIC -> Asked.NOTICES
        MomentSource.APPS -> Asked.APPS
        MomentSource.PLACES -> if (context.granted(Manifest.permission.ACCESS_FINE_LOCATION)) Asked.PLACES_ALWAYS else Asked.PLACES
    }
    val spec = PermissionSpec(
        icon = R.drawable.ic_shield_check,
        eyebrow = stringResource(asked.eyebrow),
        title = stringResource(asked.title),
        body = stringResource(asked.body),
        reasons = asked.reasons.map { stringResource(it) },
        privacy = stringResource(asked.privacy),
        allowLabel = stringResource(asked.allow),
        laterLabel = stringResource(R.string.perm_not_now),
    )
    val close = { ask(null) }
    OmbSheet(close) {
        PermissionSheetContent(
            spec,
            onAllow = {
                close()
                when (asked) {
                    Asked.NOTICES -> context.openListenerSettings()
                    Asked.APPS -> context.openUsageSettings()
                    else -> {
                        askedAt = SystemClock.elapsedRealtime()
                        question.launch(asked.permissions)
                    }
                }
            },
            onLater = close,
        ) { if (asked.inSettings) RestrictedNote { context.openAppInfo() } }
    }
}
