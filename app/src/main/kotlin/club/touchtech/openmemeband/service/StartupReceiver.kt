package club.touchtech.openmemeband.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Brings the background connection back after a reboot or an app update, if it was on, and moves what has an hour when the clock changes. */
class StartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> context.bandManager.resumeIfEnabled()
            // On a trip "at 7" means 7 there. The band's own clock is set by the service while it runs.
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> {
                val pending = goAsync()
                context.features.scope.launch(Dispatchers.IO) {
                    try { context.features.onClockChanged() } finally { pending.finish() }
                }
            }
        }
    }
}
