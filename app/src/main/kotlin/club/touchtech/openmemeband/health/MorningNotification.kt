package club.touchtech.openmemeband.health

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.Guidance
import club.touchtech.openmemeband.protocol.activity.MorningSummary
import club.touchtech.openmemeband.protocol.activity.SleepConfidence

/** What a notification without a screen of its own opens. */
internal fun openApp(context: Context, id: Int): PendingIntent = PendingIntent.getActivity(
    context, id, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
)

/**
 * Optional local morning summary notification posted once per main night when enabled by the user.
 * Idea 081: Opt-in morning summary notification. Off by default.
 */
internal object MorningNotification {
    private const val PREFS = "morning_notification"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_NIGHT = "last_night_start"
    private const val KEY_LAST_NIGHT_END = "last_night_end"
    private const val CHANNEL_ID = "morning_sleep_summary"
    private const val NOTIFICATION_ID = 41081

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun maybeNotifyLatestNight(context: Context, store: HealthStore) {
        if (!isEnabled(context)) return
        val now = System.currentTimeMillis() / 1000L
        val latest = SleepReferences.latest(store, now) ?: return
        val night = latest.night
        if (now - night.end > 86_400L) return
        if (alreadyTold(context, night.start, night.end)) return
        val stages = store.stages(night.start).map { SleepConfidence.Span(it.start, it.end) }
        val confidence = SleepConfidence.evaluate(night.start, night.end, stages)
        val observations = MorningSummary.build(
            recordedSleepMinutes = night.recordedSleepMinutes,
            sleepBaseline = latest.baseline,
            sleepStartEpochSeconds = night.start,
            tzOffsetSeconds = night.tz,
            timing = latest.timing,
            confidence = confidence,
        ).let { Guidance.morning(it, GuidancePrefs.morning(context), latest.date.dayOfWeek) } ?: return
        val body = if (observations.isNotEmpty()) {
            observations.joinToString(" · ") { formatObservation(context, it) }
        } else {
            val minutes = night.recordedSleepMinutes ?: return
            context.getString(R.string.traxk_morning_notif_fallback, formatHm(context, minutes))
        }
        postIfNew(context, night.start, night.end, body)
    }

    private fun formatHm(context: Context, minutes: Int): String =
        if (minutes >= 60) {
            context.getString(R.string.trends_dur_hm, minutes / 60, minutes % 60)
        } else {
            context.getString(R.string.trends_dur_m, minutes)
        }

    private fun formatObservation(context: Context, obs: MorningSummary.Observation): String = when (obs.kind) {
        MorningSummary.Kind.SLEEP_SHORT ->
            context.getString(R.string.traxk_morning_sleep_short, formatHm(context, obs.primaryMinutes), formatHm(context, obs.referenceMinutes))
        MorningSummary.Kind.SLEEP_LONG ->
            context.getString(R.string.traxk_morning_sleep_long, formatHm(context, obs.primaryMinutes), formatHm(context, obs.referenceMinutes))
        MorningSummary.Kind.SLEEP_ON_TARGET ->
            context.getString(R.string.traxk_morning_sleep_on_target, formatHm(context, obs.referenceMinutes))
        MorningSummary.Kind.SLEEP_MISSING ->
            context.getString(R.string.traxk_morning_sleep_missing)
        MorningSummary.Kind.BEDTIME_LATE ->
            context.getString(R.string.traxk_morning_bedtime_late, formatHm(context, obs.primaryMinutes))
        MorningSummary.Kind.BEDTIME_EARLY ->
            context.getString(R.string.traxk_morning_bedtime_early, formatHm(context, obs.primaryMinutes))
        MorningSummary.Kind.BEDTIME_CLOSE ->
            context.getString(R.string.traxk_morning_bedtime_close)
        MorningSummary.Kind.COVERAGE_LOW ->
            context.getString(R.string.traxk_morning_coverage_low, obs.coveragePercent, obs.gapCount)
        MorningSummary.Kind.COVERAGE_GOOD ->
            context.getString(R.string.traxk_morning_coverage_good, obs.coveragePercent, obs.gapCount)
    }

    /** The band can send a night again with its times moved: one that shares time with the last told is the same. */
    private fun alreadyTold(context: Context, start: Long, end: Long): Boolean {
        val lastStart = prefs(context).getLong(KEY_LAST_NIGHT, 0L)
        val lastEnd = prefs(context).getLong(KEY_LAST_NIGHT_END, lastStart)
        return start == lastStart || (start < lastEnd && end > lastStart)
    }

    fun postIfNew(context: Context, nightStartSeconds: Long, nightEndSeconds: Long, body: String) {
        if (!isEnabled(context)) return
        if (alreadyTold(context, nightStartSeconds, nightEndSeconds)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(context)
        // Not told while the user has it switched off in Android, so it isn't marked as told either.
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannelCompat(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.traxk_morning_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openApp(context, NOTIFICATION_ID))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        prefs(context).edit().putLong(KEY_LAST_NIGHT, nightStartSeconds).putLong(KEY_LAST_NIGHT_END, nightEndSeconds).apply()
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
