package club.touchtech.openmemeband.ui.settings

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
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
    val register = rememberCompanionRequest(address, onChange)
    if (!asking || address == null) return
    PermissionSheet(
        spec,
        onAllow = {
            onClose()
            register()
        },
        onDismiss = onClose,
    )
}
