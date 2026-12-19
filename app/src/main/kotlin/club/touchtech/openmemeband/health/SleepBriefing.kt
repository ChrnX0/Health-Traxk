package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.R
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Delivers one private, opt-in sleep notification from on-device data. */
internal object SleepBriefing {
    private const val PERIODIC = "sleep-briefing-daily"
    private const val ON_CHANGE = "sleep-briefing-after-sync"
    private const val CHANNEL = "health-traxk-sleep-briefing"
    private const val NOTIFICATION_ID = 17
    private val from = LocalTime.of(7, 0)
    private val to = LocalTime.of(14, 0)

    fun enabled(context: Context): Boolean = settings(context).getBoolean("enabled", false)

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        settings(context).edit().putBoolean("enabled", enabled).apply()
        if (enabled) {
            schedule(context)
            onNewData(context)
        } else {
            WorkManager.getInstance(context).apply {
                cancelUniqueWork(PERIODIC)
                cancelUniqueWork(ON_CHANGE)
            }
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
    }

    fun schedule(context: Context) {
        if (!enabled(context)) return
        val now = ZonedDateTime.now()
        val morning = now.toLocalDate().atTime(from).atZone(now.zone)
        val next = if (morning.isAfter(now)) morning else morning.plusDays(1)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SleepBriefingWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(now, next).toMillis(), TimeUnit.MILLISECONDS)
                .build(),
        )
    }

    fun onNewData(context: Context) {
        val now = ZonedDateTime.now()
        if (!enabled(context) || !hasPermission(context) || !inMorning(now)) return
        if (settings(context).getLong("delivered_day", Long.MIN_VALUE) == now.toLocalDate().toEpochDay()) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            ON_CHANGE, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SleepBriefingWorker>().build(),
        )
    }

    @Synchronized
    fun deliver(context: Context) {
        val now = ZonedDateTime.now()
        if (!enabled(context) || !hasPermission(context) || !inMorning(now)) return
        val prefs = settings(context)
        val day = now.toLocalDate()
        if (prefs.getLong("delivered_day", Long.MIN_VALUE) == day.toEpochDay()) return
        val midnight = day.atStartOfDay(now.zone).toEpochSecond()
        val night = HealthStore.get(context).sleeps(midnight, now.toEpochSecond())
            .filter { !it.nap && !it.imported && it.end <= now.toEpochSecond() }
            .filter { Instant.ofEpochSecond(it.end).atZone(now.zone).toLocalDate() == day }
            .maxByOrNull { it.recordedSleepMinutes ?: 0 } ?: return
        val minutes = night.recordedSleepMinutes ?: return
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        if (!notifications.areNotificationsEnabled()) return
        notifications.createNotificationChannel(NotificationChannel(
            CHANNEL, context.getString(R.string.traxk_sleep_briefing_title), NotificationManager.IMPORTANCE_LOW,
        ))
        if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val title = context.getString(R.string.traxk_sleep_briefing_ready)
        val publicVersion = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(title)
            .build()
        val card = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.traxk_sleep_briefing_duration, minutes / 60, minutes % 60))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
        try {
            notifications.notify(NOTIFICATION_ID, card)
            prefs.edit().putLong("delivered_day", day.toEpochDay()).apply()
        } catch (_: SecurityException) {
            // Permission can be revoked after the initial check.
        }
    }

    private fun inMorning(now: ZonedDateTime): Boolean = now.toLocalTime() >= from && now.toLocalTime() < to

    private fun settings(context: Context) = context.getSharedPreferences("sleep_briefing", Context.MODE_PRIVATE)
}

class SleepBriefingWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        SleepBriefing.deliver(applicationContext)
        Result.success()
    }
}
