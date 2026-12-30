package club.touchtech.openmemeband.health

import androidx.core.content.edit
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.plan
import club.touchtech.openmemeband.protocol.activity.BedtimeWindow
import club.touchtech.openmemeband.says
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

internal object BedtimeReminder {
    private const val PREFS = "bedtime_reminder"
    private const val WORK = "bedtime_reminder_check"
    private const val CHANNEL = "bedtime_reminder"
    private const val ID = 41025
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)
    fun minute(context: Context): Int = prefs(context).getInt("minute", 21 * 60).coerceIn(0, 1439)
    fun notificationsAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun set(context: Context, enabled: Boolean, minute: Int, now: ZonedDateTime = ZonedDateTime.now()) {
        val time = minute.coerceIn(0, 1439)
        prefs(context).edit {
            putBoolean("enabled", enabled).putInt("minute", time)
            // A new time still ahead rings today as well; one whose half hour is running would ring twice in a row.
            if (time != minute(context) && BedtimeWindow.scheduledDay(now, time) == null) remove("last_day")
        }
        EveningsStore.reminder(context, enabled && notificationsAvailable(context), now.toEpochSecond())
        if (enabled) schedule(context)
        else {
            context.plan(WORK) { cancelUniqueWork(it) }
            NotificationManagerCompat.from(context).cancel(ID)
        }
    }

    /** Also at every start, like the other daily work: with the setting on, something is always waiting. */
    fun schedule(context: Context) {
        if (!enabled(context)) return
        context.plan(WORK) {
            enqueueUniquePeriodicWork(it, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<BedtimeReminderWorker>(15, TimeUnit.MINUTES).build())
        }
    }

    fun deliver(context: Context, now: ZonedDateTime) {
        if (!enabled(context)) return
        val scheduledDay = BedtimeWindow.scheduledDay(now, minute(context)) ?: return
        val prefs = prefs(context)
        if (prefs.getLong("last_day", Long.MIN_VALUE) == scheduledDay.toEpochDay()) return
        if (!notificationsAvailable(context)) return
        val manager = NotificationManagerCompat.from(context)
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.phase9_routine_channel), NotificationManager.IMPORTANCE_LOW))
        if (system.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.phase9_routine_notification))
            .says(context.getString(R.string.phase9_routine_notification_body))
            .setContentIntent(RouteRequest.onTap(context, ID))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true).build()
        try {
            manager.notify(ID, notification)
            prefs.edit().putLong("last_day", scheduledDay.toEpochDay()).apply()
        } catch (_: SecurityException) { }
    }
}

public class BedtimeReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        BedtimeReminder.deliver(applicationContext, ZonedDateTime.now())
        return Result.success()
    }
}
