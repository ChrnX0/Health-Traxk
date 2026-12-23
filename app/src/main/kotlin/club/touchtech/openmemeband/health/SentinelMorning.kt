package club.touchtech.openmemeband.health

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.protocol.discovery.NightSentinel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The sentinel's warning on the morning itself. Off until the user turns it on, which the Discoveries screen offers only
 * after enough silent nights and an answer to every past warning. It says what moved, never what it might be.
 */
internal object SentinelMorning {
    private const val PREFS = "sentinel_morning"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST = "last_day"
    private const val CHANNEL = "sentinel_morning"
    private const val ID = 41380
    private const val HISTORY_DAYS = 365L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) = prefs(context).edit { putBoolean(KEY_ENABLED, on) }

    /**
     * After each sync with data, which goes on all night: it waits for the quiet hours and for the night to be over.
     * Reads a year of nights, so at most until the day's warning was given.
     */
    fun check(context: Context, store: HealthStore) {
        if (!enabled(context) || !WristClock.allowed(context)) return
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        if (prefs(context).getLong(KEY_LAST, Long.MIN_VALUE) == today.toEpochDay()) return
        if (PersonalAlertNotifier.quietFor(context, LocalTime.now(zone)) != null || !store.nightIsOver(today, zone)) return
        val history = DiscoveryHistory.read(context, store, today.minusDays(HISTORY_DAYS), today, zone)
        val result = NightSentinel.replay(history.readings)
        val alert = NightSentinel.morning(result, DiscoveryStore.read(context).reasons, today.toEpochDay()) ?: return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.sentinel_morning_title), NotificationManager.IMPORTANCE_DEFAULT))
        val body = context.resources.getQuantityString(R.plurals.sentinel_morning_body, alert.signals.size, alert.signals.size)
        val open = PendingIntent.getActivity(context, 0, RouteRequest.intent(context, RouteRequest.DISCOVERIES), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.sentinel_morning_heading))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID, notification)
            prefs(context).edit { putLong(KEY_LAST, today.toEpochDay()) }
        } catch (_: SecurityException) {
            // The permission was taken back since the check.
        }
    }
}
