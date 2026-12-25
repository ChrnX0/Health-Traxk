package club.touchtech.openmemeband.ui.settings

import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.components.PermissionSpec

/** "Allow location all the time", for the phone's GPS during band workouts. */
@Composable
internal fun locationPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.settings_perm_location_eyebrow),
    title = stringResource(R.string.settings_perm_location_title),
    body = stringResource(R.string.settings_perm_location_body),
    reasons = listOf(stringResource(R.string.settings_perm_location_why1), stringResource(R.string.settings_perm_location_why2)),
    privacy = stringResource(R.string.settings_perm_location_privacy),
    allowLabel = stringResource(R.string.settings_perm_open_settings),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** "Allow Health Connect", before the system's own kind-by-kind screen. */
@Composable
internal fun healthConnectPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.settings_perm_hc_eyebrow),
    title = stringResource(R.string.settings_perm_hc_title),
    body = stringResource(R.string.settings_perm_hc_body),
    reasons = listOf(stringResource(R.string.settings_perm_hc_why1), stringResource(R.string.settings_perm_hc_why2)),
    privacy = stringResource(R.string.settings_perm_hc_privacy),
    allowLabel = stringResource(R.string.settings_perm_hc_allow),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** "Wake the app near your band", before Android's companion device dialog. */
@Composable
internal fun companionPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.settings_perm_companion_eyebrow),
    title = stringResource(R.string.settings_perm_companion_title),
    body = stringResource(R.string.settings_perm_companion_body),
    reasons = listOfNotNull(
        stringResource(R.string.settings_perm_companion_why1),
        stringResource(R.string.settings_perm_companion_why2),
        if (codesNeedTheBand) stringResource(R.string.alerts_register_why_codes) else null,
        stringResource(R.string.alerts_register_why_open),
    ),
    privacy = stringResource(R.string.settings_perm_companion_privacy),
    allowLabel = stringResource(R.string.band_grant_permission),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** The same dialog, asked for what the notifications on the wrist lack without it: see [codesNeedTheBand]. */
@Composable
internal fun registerPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.alerts_register_eyebrow),
    title = stringResource(R.string.alerts_register_title),
    body = stringResource(if (codesNeedTheBand) R.string.alerts_register_codes_body else R.string.alerts_register_body),
    reasons = listOfNotNull(
        if (codesNeedTheBand) stringResource(R.string.alerts_register_why_codes) else null,
        stringResource(R.string.alerts_register_why_open),
        stringResource(R.string.alerts_register_why_answer),
        stringResource(R.string.alerts_register_why_reconnect),
    ),
    privacy = stringResource(if (codesNeedTheBand) R.string.alerts_register_codes_privacy else R.string.settings_perm_companion_privacy),
    allowLabel = stringResource(R.string.band_grant_permission),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** Whether Android has the band at [address] registered as this app's. */
internal fun Context.isCompanion(address: String?): Boolean =
    address != null && runCatching { CompanionLink.isAssociated(this, address) }.getOrDefault(false)

/** Has Android ask whether the band at [address] is this app's. [onAnswer] runs after it, also after a no, and may run twice. */
@Composable
internal fun rememberCompanionRequest(address: String?, onAnswer: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    val answered by rememberUpdatedState(onAnswer)
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        // Android 10–12 report the new association only through this result.
        if (result.resultCode == Activity.RESULT_OK && address != null) CompanionLink.observe(context, address)
        answered()
    }
    return {
        if (address != null) {
            CompanionLink.associate(
                activityContext = context,
                address = address,
                launch = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                onDone = { answered() },
                // Android says why in a code of its own.
                onFailed = { why ->
                    LogBook.w("Android didn't register the band (${why ?: "it has no way to"})")
                    messages.show(resources.getString(if (why?.toString() == "discovery_timeout") R.string.companion_not_found else R.string.companion_failed))
                },
            )
        }
    }
}
