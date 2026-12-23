package club.touchtech.openmemeband.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** How often a page asks for the list it shows: someone with the page open is waiting for what they change on the wrist. */
internal const val READ_PAGE_MS = 10_000L

/** The same for a setting, which is a short message and not a whole list. */
internal const val READ_SETTING_MS = 4_000L

/**
 * Runs [read] as the screen opens or is come back to, and every [everyMillis] while it is in view, as long as the band is
 * [connected]. For what the band keeps and lets its user change without telling the phone.
 */
@Composable
internal fun ReadWhileOpen(connected: Boolean, everyMillis: Long = READ_PAGE_MS, read: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(read)
    LaunchedEffect(owner, connected, everyMillis) {
        if (!connected) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                current()
                delay(everyMillis)
            }
        }
    }
}
