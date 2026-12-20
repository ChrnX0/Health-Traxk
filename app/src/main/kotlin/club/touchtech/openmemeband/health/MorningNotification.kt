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
import club.touchtech.openmemeband.protocol.activity.MorningSummary
import club.touchtech.openmemeband.protocol.activity.SleepBaseline
import club.touchtech.openmemeband.protocol.activity.SleepConfidence
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import java.time.ZoneId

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

    fun maybeNotifyLatestNight(context: Context, store: HealthStore) {
        if (!isEnabled(context)) return
        val now = System.currentTimeMillis() / 1000L
        val sleeps = store.sleeps(now - 16 * 86_400L, now + 86_400L)
        val entries = sleeps.map { session ->
            SleepDays.Entry(session, session.start, session.end, session.recordedSleepMinutes ?: 0, session.nap)
        }
        val nights = SleepDays.group(entries, ZoneId.systemDefault()).filter { !it.main.nap }
        val latest = nights.maxByOrNull { it.main.start } ?: return
        if (now - latest.main.end > 86_400L) return
        if (prefs(context).getLong(KEY_LAST_NIGHT, 0L) == latest.main.start) return

        val start = latest.date.minusDays(14)
        val previous = nights.filter { !it.date.isBefore(start) && it.date.isBefore(latest.date) }.map { it.main }
        val baseline = SleepBaseline.from(previous.map { it.recordedSleepMinutes })
        val timing = SleepTiming.from(previous.map { SleepTiming.localMinute(it.start, it.tz) })
        val stages = store.stages(latest.main.start).map { SleepConfidence.Span(it.start, it.end) }
        val confidence = SleepConfidence.evaluate(latest.main.start, latest.main.end, stages)
        val observations = MorningSummary.build(
            recordedSleepMinutes = latest.main.recordedSleepMinutes,
            sleepBaseline = baseline,
            sleepStartEpochSeconds = latest.main.start,
            tzOffsetSeconds = latest.main.tz,
            timing = timing,
            confidence = confidence,
        )
        val body = if (observations.isNotEmpty()) {
            observations.joinToString(" · ") { formatObservation(context, it) }
        } else {
            val minutes = latest.main.recordedSleepMinutes ?: return
            context.getString(R.string.traxk_morning_notif_fallback, formatHm(context, minutes))
        }
        postIfNew(context, latest.main.start, body)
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
