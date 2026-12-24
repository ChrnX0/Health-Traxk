package club.touchtech.openmemeband.ui.components

import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.ui.settings.findActivity
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Covers [content] with the lock screen while [SensitiveLock.locked] (idea 085). The content stays
 * composed underneath, so navigation survives the unlock, but its semantics are cleared so TalkBack
 * cannot read measurements through the cover.
 */
@Composable
internal fun SensitiveLockGate(content: @Composable () -> Unit) {
    val locked by SensitiveLock.locked.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val title = stringResource(R.string.phase10_lock_prompt_title)
    val subtitle = stringResource(R.string.phase10_lock_prompt_open)
    val unlock: () -> Unit = {
        context.findActivity()?.let { activity -> scope.launch { SensitiveLock.authenticate(activity, title, subtitle) } }
    }
    Box(Modifier.fillMaxSize()) {
        Box(if (locked) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) { content() }
        if (locked) {
            // Ask once per lock, as soon as the app is in front; after a cancel the button asks again.
            LaunchedEffect(Unit) {
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                unlock()
            }
            Box(Modifier.fillMaxSize().background(Omb.colors.surface))
            // Open sheets and dialogs have windows of their own, above the app's: the cover needs one too.
            Dialog(
                onDismissRequest = { context.findActivity()?.moveTaskToBack(true) },
                properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) { LockCover(unlock) }
        }
    }
}

@Composable
private fun LockCover(unlock: () -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .background(Omb.colors.surface)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconTile(R.drawable.ic_lock, size = 64.dp)
        Text(
            stringResource(R.string.phase10_lock_screen_title),
            style = Omb.text.sheetTitle,
            color = Omb.colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.phase10_lock_screen_body),
            style = Omb.text.body,
            color = Omb.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        PillButton(stringResource(R.string.phase10_lock_unlock), unlock)
    }
}

/**
 * Wraps an export of measurements (idea 085): runs it at once when the lock is off or was just
 * unlocked, otherwise asks for biometrics or the screen lock first and runs it only on success.
 */
@Composable
internal fun rememberSensitiveExport(): (action: () -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.phase10_lock_prompt_title)
    val subtitle = stringResource(R.string.phase10_lock_prompt_export)
    return remember(context, scope, title, subtitle) {
        { action ->
            if (!SensitiveLock.exportNeedsAuth(context)) {
                action()
            } else {
                // Without an activity there is no prompt to show, so the export does not run.
                context.findActivity()?.let { activity ->
                    scope.launch { if (SensitiveLock.authenticate(activity, title, subtitle)) action() }
                }
            }
        }
    }
}
