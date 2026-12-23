package club.touchtech.openmemeband.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** What the screens take for the time. A test can't move the phone's clock, so it moves this one. */
internal object ScreenClock {
    @Volatile var millis: () -> Long = System::currentTimeMillis
}

/**
 * The time in milliseconds, read again at each full [everyMillis] and at once when the app is opened again: delay() stands still
 * while the phone sleeps, so the last reading a screen has in the morning is of the evening.
 */
@Composable
internal fun rememberMillis(everyMillis: Long): Long {
    val owner = LocalLifecycleOwner.current
    val now by produceState(ScreenClock.millis(), owner, everyMillis) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = ScreenClock.millis()
                delay(everyMillis - value % everyMillis)
            }
        }
    }
    return now
}
