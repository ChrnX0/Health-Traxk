package club.touchtech.openmemeband.ui.settings

import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSpec

/** Since Android 15 only an app with a band registered gets the texts with verification codes. */
internal val codesNeedTheBand: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

/** What the switch that registers the band does. */
@Composable
internal fun companionSubtitle(): String = stringResource(if (codesNeedTheBand) R.string.settings_companion_codes_sub else R.string.settings_companion_sub)

/**
 * While [asking], says with [spec] why to register the band at [address] with Android, and does it. The dialog of Android's answers
 * after the sheet is gone, so this stays on the page.
 */
@Composable
internal fun RegisterBand(address: String?, asking: Boolean, spec: PermissionSpec, onClose: () -> Unit, onChange: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        // Android 10–12 report the new association only through this result.
        if (result.resultCode == Activity.RESULT_OK && address != null) CompanionLink.observe(context, address)
        onChange()
    }
    if (!asking || address == null) return
    PermissionSheet(
        spec,
        onAllow = {
            onClose()
            CompanionLink.associate(
                activityContext = context,
                address = address,
                launch = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                onDone = { onChange() },
                onFailed = { error -> messages.show(resources.getString(R.string.companion_failed, error?.toString() ?: "?")) },
            )
        },
        onDismiss = onClose,
    )
}
