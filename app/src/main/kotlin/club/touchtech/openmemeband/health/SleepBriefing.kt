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
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.protocol.activity.SleepEvidence
import club.touchtech.openmemeband.protocol.activity.SleepMorningNight
import club.touchtech.openmemeband.protocol.activity.SleepMorningReference
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.WakeSchedule
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.today.formatMinutes
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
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

    /** Whether this morning's summary is this one's to give. On the days left out, the short morning notice still comes. */
    fun coversToday(context: Context, today: DayOfWeek = ZonedDateTime.now().dayOfWeek): Boolean = enabled(context) && WakeSchedule.includes(today, days(context))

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

    fun schedule(context: Context, change: DailyWork.Change = DailyWork.Change.KEEP) {
        if (!enabled(context)) return
        DailyWork.schedule(context, PERIODIC, SleepBriefingWorker::class.java, from, change)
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
            .byDay(now.zone).lastOrNull() ?: return
        val minutes = night.sleptMinutes ?: return
        val stages = store.stages(night.main.start)
        val diary = SleepDiaryStore.all(context)
        val past = store.sleeps(day.minusDays(14).atStartOfDay(now.zone).toEpochSecond(), midnight)
            .filter { it.end < midnight }.byDay(now.zone).filter { it.sleptMinutes != null }
            .map { SleepMorningNight(it.date, it.sleptMinutes, diary[it.date.toEpochDay()]?.isAtypicalContext() == true) }
        val reference = SleepMorningReference.from(day, past)
        val lines = buildList {
            add(context.getString(R.string.traxk_sleep_briefing_duration, formatMinutes(minutes)))
            if (stages.isNotEmpty()) {
                val evidence = SleepEvidence.of(night.main.start, night.main.end, stages.map { SleepSegment(it.start, it.end, it.stage) }, null)
                add(context.getString(R.string.traxk_sleep_evidence_stages, evidence.stagedPercent))
            }
            if (reference != null) add(context.getString(R.string.traxk_sleep_briefing_reference,
                formatMinutes(reference.medianMinutes), context.counted(R.plurals.count_nights, reference.nights)))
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
            .setContentText(context.getString(R.string.traxk_sleep_briefing_duration, formatMinutes(minutes)))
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
        // Also after the one a sync asks for: it only says again when the next morning is.
        SleepBriefing.schedule(applicationContext, DailyWork.Change.MOVE)
        Result.success()
    }
}
