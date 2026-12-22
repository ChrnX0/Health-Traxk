package club.touchtech.openmemeband.features

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Screen
import club.touchtech.openmemeband.protocol.rules.Trigger

/**
 * Offers the screen a rule asks for. Android doesn't let an app open one by itself from the background,
 * and doing it over what the user has on screen would be rude, so it is a notification to tap.
 */
internal object AutomationNotifier {
    private const val CHANNEL = "automation_rules"
    private const val NOTIFICATION_ID = 41350

    fun allowed(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun offer(context: Context, rule: AutomationRule, screen: Screen): Boolean {
        val trigger = rule.trigger as? Trigger.HeartHigh ?: return false
        if (!allowed(context)) return false
        val system = context.getSystemService(NotificationManager::class.java) ?: return false
        system.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.rules_title), NotificationManager.IMPORTANCE_HIGH))
        val breathe = screen == Screen.BREATHING
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID + screen.ordinal,
            RouteRequest.intent(context, if (breathe) RouteRequest.BREATHING else RouteRequest.HEART),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = context.getString(if (breathe) R.string.rules_heart_breathe_body else R.string.rules_heart_body, trigger.bpm, trigger.minutes)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.rules_heart_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            // The permission was taken back since [allowed].
            false
        }
    }
}
