package club.touchtech.openmemeband.features

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.os.Build
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Sends [ring] at [at], on the clock of [android.os.SystemClock.elapsedRealtime], even with the phone asleep: a coroutine's delay()
 * stands still then.
 */
@SuppressLint("MissingPermission") // canScheduleExactAlarms() is asked just before use
internal fun AlarmManager.wakeAt(at: Long, ring: PendingIntent) {
    // From Android 13 on the app may always ask for the exact moment (USE_EXACT_ALARM). On Android 12 only one that isn't held
    // back to save battery may, as one linked to a band usually is. For any other the alarm may be some minutes late.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || canScheduleExactAlarms()) {
        setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, ring)
    } else {
        setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, ring)
    }
}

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
