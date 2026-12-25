package club.touchtech.openmemeband.ui.alerts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.settings.RegisterBand
import club.touchtech.openmemeband.ui.settings.codesNeedTheBand
import club.touchtech.openmemeband.ui.settings.registerPermissionSpec
import kotlinx.coroutines.flow.map

/** Registering the band, for the page that says what the wrist lacks without it. */
internal class RegisterHint(val shown: Boolean, val ask: () -> Unit)

/** [resume] changes when the user is back on the page, maybe from Android's settings. */
@Composable
internal fun rememberRegisterHint(resume: Int): RegisterHint {
    val context = LocalContext.current
    val address by remember { context.bandManager.settings.settings.map { it.band?.address } }.collectAsStateWithLifecycle(null)
    var changed by remember { mutableIntStateOf(0) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val registered = remember(resume, changed) { CompanionLink.any(context) }
    RegisterBand(address, asking, registerPermissionSpec(), onClose = { asking = false }, onChange = { changed++ })
    return RegisterHint(address != null && !registered) { asking = true }
}

@Composable
internal fun RegisterHintRow(hint: RegisterHint) = RowGroup {
    row { HintRow(stringResource(if (codesNeedTheBand) R.string.alerts_register_codes else R.string.alerts_register), stringResource(R.string.alerts_allow), hint.ask) }
}
