package club.touchtech.openmemeband.features

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import club.touchtech.openmemeband.features

/**
 * Wakes the phone up when a notification has to buzz on the band again. A coroutine's delay() stands still while the phone sleeps,
 * which is just when nobody has seen the notification.
 */
internal object RepeatAlarm {
    /** [at] is on the clock of [android.os.SystemClock.elapsedRealtime]; null takes the alarm away. */
    fun set(context: Context, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val ring = PendingIntent.getBroadcast(context, 0, Intent(context, Receiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) alarms.cancel(ring) else alarms.wakeAt(at, ring)
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stayAwakeFor(context) { context.features.notifications.repeatDue() }
    }
}
