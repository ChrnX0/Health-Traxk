package club.touchtech.openmemeband.omron

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.showsNotices

/** The phone's notification that a scale or a monitor is no longer read by itself, with what the person has to do about it. One for each of them. */
internal object OmronNotice {
    private const val CHANNEL = "omron_alone"

    /** Which trouble was told of each of them, by its name. */
    private const val PREFS = "omron_notice"

    /** Whether the person would see it. */
    fun allowed(context: Context): Boolean = context.showsNotices(CHANNEL)

    /**
     * Tells [why] the app can't go on by itself, once: of the same thing it finds out again every half hour, or as it starts, and who has swiped the
     * notice away knows. With null it goes on, or isn't meant to any more, and the notice is taken back.
     */
    @Synchronized
    fun tell(context: Context, model: OmronModel, why: OmronTrouble?) {
        val told = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val known = told.getString(model.name, null)
        val shown = NotificationManagerCompat.from(context)
        val text = why?.let { text(context, it) }
        if (text == null) {
            if (known == null) return
            shown.cancel(id(model))
            told.edit { remove(model.name) }
            return
        }
        if (known == why.name) return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        // Without a sound: what was measured stays on the device until then.
        system.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.omron_told_channel), NotificationManager.IMPORTANCE_LOW))
        // The page of the device and Controle tell it too. Here it is told once it can be seen.
        if (!allowed(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(if (model == OmronModel.SCALE) R.string.omron_told_scale else R.string.omron_told_monitor))
            .says(text)
            .setContentIntent(RouteRequest.onTap(context, id(model), if (model == OmronModel.SCALE) RouteRequest.SCALE else RouteRequest.MONITOR))
            .setAutoCancel(true)
            .build()
        try {
            shown.notify(id(model), notification)
            told.edit { putString(model.name, why.name) }
        } catch (_: SecurityException) {
            // Notifications were switched off just now.
        }
    }

    private fun id(model: OmronModel) = if (model == OmronModel.SCALE) 41430 else 41431

    /** What is to be done, and then the reason. Null for what passes without the person. */
    private fun text(context: Context, why: OmronTrouble): String? {
        @StringRes val reason = when (why) {
            OmronTrouble.NOT_PAIRED -> R.string.omron_told_not_paired
            OmronTrouble.BOND_LOST -> R.string.omron_told_bond_lost
            OmronTrouble.ANOTHER_KEY -> R.string.omron_told_another_key
            OmronTrouble.NOT_KEPT -> R.string.omron_told_not_kept
            OmronTrouble.ASKS -> return context.getString(R.string.omron_told_asks)
            else -> return null
        }
        return context.getString(R.string.omron_told_pair) + " " + context.getString(reason)
    }
}
