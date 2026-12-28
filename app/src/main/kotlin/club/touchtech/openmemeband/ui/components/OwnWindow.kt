package club.touchtech.openmemeband.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import club.touchtech.openmemeband.data.SensitiveLock
import kotlinx.coroutines.flow.first

/** The windows open over a tab, which stays composed under the pages. [covered] is whether one lies over it. */
internal class TabWindows(private val covered: () -> Boolean) {
    private val open = mutableListOf<() -> Unit>()

    val wait: Boolean get() = covered()

    /** What was tapped outside the app comes in: they close, as if the person had tapped beside them. */
    fun giveWay() = open.toList().forEach { it() }

    fun opened(close: () -> Unit) {
        open += close
    }

    fun closed(close: () -> Unit) {
        open -= close
    }
}

/** Those of the tab this is in; none on a page, whose windows go away with it. */
internal val LocalTabWindows = staticCompositionLocalOf<TabWindows?> { null }

/**
 * Around every sheet, dialog and calendar. Android puts each in a window of its own, in front of everything in the app: what is open over
 * a tab would lie on the page that a notification opens, and one that comes up by itself, as when its card has read its data again, on the
 * lock. So it waits for the unlock, and for the page over its tab to be left.
 */
@Composable
internal fun OwnWindow(onDismiss: () -> Unit, window: @Composable () -> Unit) {
    val tab = LocalTabWindows.current
    val dismiss by rememberUpdatedState(onDismiss)
    DisposableEffect(tab) {
        val close = { dismiss() }
        tab?.opened(close)
        onDispose { tab?.closed(close) }
    }
    // One already up stays: the lock comes in front of it, and what was being written in it is still there afterwards.
    var unlocked by remember { mutableStateOf(!SensitiveLock.locked.value) }
    LaunchedEffect(Unit) {
        SensitiveLock.locked.first { !it }
        unlocked = true
    }
    if (unlocked && tab?.wait != true) CompositionLocalProvider(LocalNamesOfLine provides null, LocalOnSheet provides false, content = window)
}
