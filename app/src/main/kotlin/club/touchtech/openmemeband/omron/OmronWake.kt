package club.touchtech.openmemeband.omron

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import club.touchtech.openmemeband.features.wakeAt
import club.touchtech.openmemeband.protocol.omron.OmronModel

/**
 * Wakes the app for a device that is read by itself: when Android hears it call, and when the time is up for which it was left alone. The app may be
 * closed then, and the phone asleep.
 */
internal class OmronWake : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit

    companion object {
        private const val CALLED = "called"
        private const val RESTED = "rested"
        private const val MODEL = "model"
        private const val AFTER = "after"
        private const val WOKE = "woke"

        /** Which device [intent] is about. */
        fun model(intent: Intent): OmronModel? = OmronModel.entries.firstOrNull { it.name == intent.getStringExtra(MODEL) }

        /** What Android sends when it hears the device call. */
        fun call(context: Context, model: OmronModel): PendingIntent = checkNotNull(call(context, model, PendingIntent.FLAG_UPDATE_CURRENT))

        /** The one that was made the last time, if it is still good. */
        fun lastCall(context: Context, model: OmronModel): PendingIntent? = call(context, model, PendingIntent.FLAG_NO_CREATE)

        /**
         * Android writes into it who called, so it has to be open for that: safe, for it goes to this class and to no other. Whether it is open is part
         * of what makes it the same one, so whoever looks for the last one has to say it too.
         */
        private fun call(context: Context, model: OmronModel, how: Int): PendingIntent? {
            val open = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            return PendingIntent.getBroadcast(context, model.ordinal, about(context, model, CALLED), how or open)
        }

        /** Tells the device's [OmronWatch] after [inMs] that the time is up, waking the phone for it if it [wakes]. Null takes back what was set before. */
        fun ring(context: Context, model: OmronModel, inMs: Long?, wakes: Boolean) {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            val news = about(context, model, RESTED).putExtra(AFTER, inMs).putExtra(WOKE, wakes)
            val ring = PendingIntent.getBroadcast(context, model.ordinal, news, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val at = SystemClock.elapsedRealtime() + (inMs ?: return alarms.cancel(ring))
            if (wakes) alarms.wakeAt(at, ring) else alarms.set(AlarmManager.ELAPSED_REALTIME, at, ring)
        }

        private fun about(context: Context, model: OmronModel, what: String) = Intent(context, OmronWake::class.java).setAction(what).putExtra(MODEL, model.name)
    }
}
