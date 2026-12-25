package club.touchtech.openmemeband.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Where a task runs that goes on when the phone is turned, and ends when its page or window closes. What the task changes has to be kept
 * with `retain`: what `remember` and `rememberSaveable` hold is another object on the new screen, and nobody would see the change.
 */
@Composable
internal fun retainScope(): CoroutineScope = retain { RetainedScope() }.scope

private class RetainedScope : RetainObserver {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onRetained() = Unit
    override fun onEnteredComposition() = Unit
    override fun onExitedComposition() = Unit
    override fun onRetired() = scope.cancel()
    override fun onUnused() = scope.cancel()
}
