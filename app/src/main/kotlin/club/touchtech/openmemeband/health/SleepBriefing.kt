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
import club.touchtech.openmemeband.protocol.activity.SleepEvidence
import club.touchtech.openmemeband.protocol.activity.SleepMorningNight
import club.touchtech.openmemeband.protocol.activity.SleepMorningReference
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.WakeSchedule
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

    fun days(context: Context): Int = settings(context).getInt("days", WakeSchedule.ALL_DAYS) and WakeSchedule.ALL_DAYS

    fun setDays(context: Context, days: Int) {
        settings(context).edit().putInt("days", days and WakeSchedule.ALL_DAYS).apply()
        onNewData(context)
    }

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
        if (!enabled(context) || !hasPermission(context) || !inMorning(now) || !WakeSchedule.includes(now.dayOfWeek, days(context))) return
        if (settings(context).getLong("delivered_day", Long.MIN_VALUE) == now.toLocalDate().toEpochDay()) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            ON_CHANGE, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SleepBriefingWorker>().build(),
        )
    }

    @Synchronized
    fun deliver(context: Context) {
        val now = ZonedDateTime.now()
        if (!enabled(context) || !hasPermission(context) || !inMorning(now) || !WakeSchedule.includes(now.dayOfWeek, days(context))) return
        val prefs = settings(context)
        val day = now.toLocalDate()
        if (prefs.getLong("delivered_day", Long.MIN_VALUE) == day.toEpochDay()) return
        val midnight = day.atStartOfDay(now.zone).toEpochSecond()
        val store = HealthStore.get(context)
        val night = store.sleeps(midnight, now.toEpochSecond())
            .filter { !it.nap && !it.imported && it.end <= now.toEpochSecond() }
            .filter { Instant.ofEpochSecond(it.end).atZone(now.zone).toLocalDate() == day }
            .maxByOrNull { it.recordedSleepMinutes ?: 0 } ?: return
        val minutes = night.recordedSleepMinutes ?: return
        val stages = store.stages(night.start)
        val notes = context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE)
        val past = store.sleeps(day.minusDays(14).atStartOfDay(now.zone).toEpochSecond(), midnight)
            .filter { !it.nap && it.end < midnight && it.recordedSleepMinutes != null }
            .map {
                val wakeDay = Instant.ofEpochSecond(it.end).atZone(now.zone).toLocalDate()
                SleepMorningNight(wakeDay, it.recordedSleepMinutes, notes.getBoolean("atypical_${wakeDay.toEpochDay()}", false))
            }
        val reference = SleepMorningReference.from(day, past)
        val lines = buildList {
            add(context.getString(R.string.traxk_sleep_briefing_duration, minutes / 60, minutes % 60))
            if (stages.isNotEmpty()) {
                val evidence = SleepEvidence.of(night.start, night.end, stages.map { SleepSegment(it.start, it.end, it.stage) }, null)
                add(context.getString(R.string.traxk_sleep_evidence_stages, evidence.stagedPercent))
            }
            if (reference != null) add(context.getString(R.string.traxk_sleep_briefing_reference,
                reference.medianMinutes / 60, reference.medianMinutes % 60, reference.nights))
        }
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
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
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
