package club.touchtech.openmemeband.features

import android.content.BroadcastReceiver
import android.content.Context
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Does an alarm's [work] and keeps the phone awake until what it sent has left for the band: Android lets the phone go back to
 * sleep the moment the receiver is done, and messages go out on a thread of their own.
 */
internal fun BroadcastReceiver.stayAwakeFor(context: Context, work: suspend () -> Unit) {
    val pending = goAsync()
    context.features.scope.launch(Dispatchers.IO) {
        try {
            work()
            context.bandManager.connection.awaitSent()
        } finally {
            pending.finish()
        }
    }
}
