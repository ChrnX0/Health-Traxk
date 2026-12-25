package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.protocol.activity.Guidance
import club.touchtech.openmemeband.protocol.activity.MorningSummary
import club.touchtech.openmemeband.protocol.activity.SleepConfidence
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.today.formatMinutes
import java.time.LocalDate

/** Minutes more of sleep that make a night worth telling again after its notice was dismissed. */
private const val GREW_MIN = 30

/**
 * Whether the night told in notice [id] is worth telling again. The band sends a night while it is still being slept,
 * and a second stretch hours later: the notice on screen follows it, and one already dismissed comes back only when
 * much more was slept than it said.
 */
internal fun nightMoved(context: Context, id: Int, text: String, toldMinutes: Int, minutes: Int?): Boolean {
    val shown = context.getSystemService(NotificationManager::class.java)?.activeNotifications?.firstOrNull { it.id == id }
    return if (shown != null) shown.notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() != text
    else toldMinutes > 0 && minutes != null && minutes - toldMinutes >= GREW_MIN
}

/** An observation in words, the same on the notice and on the page. */
internal fun MorningSummary.Observation.words(resources: Resources): String {
    val slept = formatMinutes(measuredMinutes)
    val off = formatMinutes(primaryMinutes)
    fun usual(minutes: Int) = resources.onDays(formatMinutes(minutes), usualOf)
    return when (kind) {
        MorningSummary.Kind.SLEEP_SHORT -> resources.getString(R.string.traxk_morning_sleep_short, slept, off, usual(referenceMinutes))
        MorningSummary.Kind.SLEEP_LONG -> resources.getString(R.string.traxk_morning_sleep_long, slept, off, usual(referenceMinutes))
        MorningSummary.Kind.SLEEP_ON_TARGET ->
            resources.getString(R.string.traxk_morning_sleep_on_target, slept, formatMinutes(usualRange.first), usual(usualRange.last))
        MorningSummary.Kind.SLEEP_MEASURED -> resources.getString(R.string.traxk_morning_sleep, slept)
        MorningSummary.Kind.SLEEP_MISSING -> resources.getString(R.string.traxk_morning_sleep_missing)
        MorningSummary.Kind.BEDTIME_LATE -> resources.getString(R.string.traxk_morning_bedtime_late, off)
        MorningSummary.Kind.BEDTIME_EARLY -> resources.getString(R.string.traxk_morning_bedtime_early, off)
        MorningSummary.Kind.BEDTIME_CLOSE -> resources.getString(R.string.traxk_morning_bedtime_close)
        MorningSummary.Kind.COVERAGE_LOW, MorningSummary.Kind.COVERAGE_GOOD ->
            if (gapCount == 0) resources.getString(R.string.traxk_morning_coverage, coveragePercent)
            else resources.counted(R.plurals.traxk_morning_coverage_gaps, gapCount, coveragePercent)
    }
}

/**
 * Optional local morning summary notification, one for each night, when enabled by the user.
 * Idea 081: Opt-in morning summary notification. Off by default.
 */
internal object MorningNotification {
    private const val PREFS = "morning_notification"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_NIGHT = "last_night_start"
    private const val KEY_LAST_NIGHT_END = "last_night_end"
    private const val KEY_LAST_NIGHT_MINUTES = "last_night_minutes"
    private const val CHANNEL_ID = "morning_sleep_summary"
    private const val NOTIFICATION_ID = 41081

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** One at a time: with two parts of a night in a row, the run that has read only the first may still be about to tell it, over the notice of the whole. */
    @Synchronized
    fun maybeNotifyLatestNight(context: Context, store: HealthStore) {
        if (!isEnabled(context)) return
        val now = System.currentTimeMillis() / 1000L
        val latest = SleepReferences.latest(context, store, now) ?: return
        if (now - latest.night.last.end > 86_400L) return
        val (night, stages) = latest.night.whole { store.stages(it) }
        val confidence = SleepConfidence.evaluate(night.start, night.end, stages.map { SleepConfidence.Span(it.start, it.end) })
        val observations = MorningSummary.build(
            recordedSleepMinutes = latest.sleptMinutes,
            usualSleep = latest.usual,
            sleepStartEpochSeconds = night.start,
            tzOffsetSeconds = night.tz,
            timing = latest.timing,
            confidence = confidence,
        ).let { Guidance.morning(it, GuidancePrefs.morning(context), latest.date.dayOfWeek) } ?: return
        val body = if (observations.isNotEmpty()) {
            observations.joinToString(" ") { it.words(context.resources) }
        } else {
            val minutes = latest.sleptMinutes ?: return
            context.getString(R.string.traxk_morning_sleep, formatMinutes(minutes))
        }
        postIfNew(context, night.start, night.end, body, latest.sleptMinutes, latest.date)
    }

    /** The band can send a night again with its times moved: one that shares time with the last told is the same. */
    private fun alreadyTold(context: Context, start: Long, end: Long): Boolean {
        val lastStart = prefs(context).getLong(KEY_LAST_NIGHT, 0L)
        val lastEnd = prefs(context).getLong(KEY_LAST_NIGHT_END, lastStart)
        return start == lastStart || (start < lastEnd && end > lastStart)
    }

    /** Opens on [day], the night's own; without one, on the newest night. */
    fun postIfNew(context: Context, nightStartSeconds: Long, nightEndSeconds: Long, body: String, minutes: Int? = null, day: LocalDate? = null) {
        if (!isEnabled(context)) return
        val told = alreadyTold(context, nightStartSeconds, nightEndSeconds)
        if (told && !nightMoved(context, NOTIFICATION_ID, body, prefs(context).getInt(KEY_LAST_NIGHT_MINUTES, 0), minutes)) return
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
            .says(body)
            .setContentIntent(RouteRequest.onTap(context, NOTIFICATION_ID, RouteRequest.SLEEP, day))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(told)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        prefs(context).edit().putLong(KEY_LAST_NIGHT, nightStartSeconds).putLong(KEY_LAST_NIGHT_END, nightEndSeconds)
            .putInt(KEY_LAST_NIGHT_MINUTES, minutes ?: 0).apply()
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
