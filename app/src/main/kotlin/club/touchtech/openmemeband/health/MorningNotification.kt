package club.touchtech.openmemeband.health

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R

/**
 * Optional local morning summary notification posted once per main night when enabled by the user.
 * Idea 081: Opt-in morning summary notification. Off by default.
 */
internal object MorningNotification {
    private const val PREFS = "morning_notification"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_NIGHT = "last_night_start"
    private const val CHANNEL_ID = "morning_sleep_summary"
    private const val NOTIFICATION_ID = 41081

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun postIfNew(context: Context, nightStartSeconds: Long, body: String) {
        if (!isEnabled(context)) return
        val p = prefs(context)
        if (p.getLong(KEY_LAST_NIGHT, 0L) == nightStartSeconds) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.traxk_morning_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        p.edit().putLong(KEY_LAST_NIGHT, nightStartSeconds).apply()
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.traxk_morning_notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }
}
