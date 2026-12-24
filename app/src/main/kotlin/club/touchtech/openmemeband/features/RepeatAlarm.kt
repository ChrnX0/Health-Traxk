package club.touchtech.openmemeband.features

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import club.touchtech.openmemeband.features

/**
 * Wakes the phone up when a notification has to buzz on the band again. A coroutine's delay() stands still while the phone sleeps,
 * which is just when nobody has seen the notification.
 */
internal object RepeatAlarm {
    /** [at] is on the clock of [android.os.SystemClock.elapsedRealtime]; null takes the alarm away. */
    @SuppressLint("MissingPermission") // canScheduleExactAlarms() is asked just before use
    fun set(context: Context, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val ring = PendingIntent.getBroadcast(context, 0, Intent(context, Receiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        when {
            at == null -> alarms.cancel(ring)
            // From Android 13 on the app may always ask for the exact moment (USE_EXACT_ALARM). On Android 12 only one that isn't held
            // back to save battery may, as one linked to a band usually is. For any other the alarm may be some minutes late.
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms() -> alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, ring)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, ring)
        }
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stayAwakeFor(context) { context.features.notifications.repeatDue() }
    }
}
