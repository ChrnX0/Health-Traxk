package club.touchtech.openmemeband.features

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Metric
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.LiveWords
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.timeFormat
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/** What a notice that changes in place says now. On a way, the next turn can't wait as long as the minutes left of an order. */
internal data class LiveReading(val words: LiveWords, val navigation: Boolean)

/**
 * Tells the notices that change in place from the others: those with a bar, with a clock that runs, or with a place in the status bar of
 * the phone. Android has marks for them and Samsung has its own, with words that may stand nowhere else, so it reads both.
 */
internal class LiveReader(private val context: Context) {
    private val hiddenTexts = HiddenTexts(context)

    /** Null for a notice like any other. [known]: it was one of these before. [sounds]: the phone makes itself heard for it. */
    fun read(sbn: StatusBarNotification, known: Boolean, sounds: Boolean, now: Long): LiveReading? {
        val n = sbn.notification
        if (sbn.packageName == context.packageName || hasItsOwnWay(n)) return null
        val samsung = n.extras.getInt(SAMSUNG + "style") == 1
        val percent = (if (n.extras.getBoolean(NotificationCompat.EXTRA_PROGRESS_INDETERMINATE)) null else n.extras.percent(PROGRESS, PROGRESS_MAX))
            ?: if (samsung) n.extras.percent(SAMSUNG + "progress", SAMSUNG + "progressMax") else null
        if (percent == null && !samsung && !changesInPlace(n, known, sounds)) return null
        val short = n.extras.says(NotificationCompat.EXTRA_TEXT)
        if (short != null && hiddenTexts.why(short) != null) return null

        fun samsungSays(name: String) = if (samsung) n.extras.says(SAMSUNG + name) else null
        val title = samsungSays("primaryInfo") ?: n.extras.says(NotificationCompat.EXTRA_TITLE) ?: samsungSays("nowbarPrimaryInfo")
        val text = samsungSays("secondaryInfo") ?: samsungSays("nowbarSecondaryInfo")
            // A text at length counts only with the style that shows it.
            ?: n.extras.says(NotificationCompat.EXTRA_BIG_TEXT)?.takeIf { n.extras.containsKey(NotificationCompat.EXTRA_TEMPLATE) } ?: short
            ?: n.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.lastOrNull()?.toString()?.ifBlank { null }
            ?: n.extras.says(NotificationCompat.EXTRA_SUB_TEXT)
        // The figures come first: they have their names, and the few letters of the status bar are one of them without it.
        val extras = figures(n, now) + listOfNotNull(NotificationCompat.getShortCriticalText(n)?.ifBlank { null }, chronometer(n, now))
        if (title == null && text == null && extras.isEmpty() && percent == null) return null
        val name = title ?: if (text == null) context.appLabel(sbn.packageName) else ""
        return LiveReading(LiveWords(name, text.orEmpty(), extras, percent), navigation = n.category == Notification.CATEGORY_NAVIGATION)
    }

    /** Whether the phone makes itself heard for a notice. Android decides it from the same things, and tells nobody in time. [again]: it was there already. */
    fun sounds(n: Notification, ranking: Ranking?, again: Boolean): Boolean = when {
        again && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 -> false
        n.flags and FLAG_SILENT != 0 -> false
        // Another one of its group sounds for it.
        n.group != null && n.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY -> false
        ranking == null -> true
        ranking.importance < NotificationManager.IMPORTANCE_DEFAULT -> false
        else -> ranking.channel?.let { it.sound != null || it.shouldVibrate() } ?: true
    }

    /** Calls, music, alarms and chats, which go to the wrist in other ways or don't go, and what only stands for a group. */
    private fun hasItsOwnWay(n: Notification): Boolean = n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.category in OTHER_KINDS ||
        n.extras.getString(NotificationCompat.EXTRA_TEMPLATE)?.substringAfterLast('$') in OTHER_STYLES || n.extras.containsKey(NotificationCompat.EXTRA_MEDIA_SESSION)

    private fun changesInPlace(n: Notification, known: Boolean, sounds: Boolean): Boolean {
        if (n.flags and FLAG_PROMOTED != 0) return true
        // Where nobody knows how far it is any more, it is not over yet.
        if (n.flags and Notification.FLAG_ONGOING_EVENT == 0) return known && n.extras.getBoolean(NotificationCompat.EXTRA_PROGRESS_INDETERMINATE)
        // A notice that stays, and that the phone sounds for, has something to say. One that only stays says that its app is at work.
        return known || sounds || NotificationCompat.isRequestPromotedOngoing(n) || NotificationCompat.getUsesChronometer(n) ||
            n.category in KINDS || n.extras.containsKey(METRICS)
    }

    private fun chronometer(n: Notification, now: Long): String? =
        if (!NotificationCompat.getUsesChronometer(n) || n.`when` == 0L) null else clock(n.`when`, n.extras.getBoolean(NotificationCompat.EXTRA_CHRONOMETER_COUNT_DOWN), now)

    /** Where a clock that runs began, or when it ends. The wrist can't make it run, so it is told the hour. */
    private fun clock(at: Long, down: Boolean, now: Long): String? =
        if (at > now != down) null else context.getString(if (down) R.string.live_until else R.string.live_since, hour(at, now))

    private fun hour(at: Long, now: Long): String {
        val zone = ZoneId.systemDefault()
        val time = Instant.ofEpochMilli(at).atZone(zone).format(timeFormat(context, locale))
        if (abs(at - now) < DateUtils.DAY_IN_MILLIS) return time
        // A day with its hour, as every page writes it.
        fun dayOf(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        return context.getString(R.string.workouts_day_at, context.resources.dayName(dayOf(at), true, dayOf(now), locale), time)
    }

    /** The figures of Android 17, each after its name, which may be a unit: "Ritmo: 5:12 /km", "bpm: 142". */
    @SuppressLint("RestrictedApi") // the only reader of the style of another app's notice; LiveReadingTest holds it to what AndroidX writes
    private fun figures(n: Notification, now: Long): List<String> {
        if (!n.extras.containsKey(METRICS)) return emptyList()
        val style = NotificationCompat.Style.extractStyleFromNotification(n) as? NotificationCompat.MetricStyle ?: return emptyList()
        return style.metrics.take(SHOWN).mapNotNull { metric -> told(metric.value, now)?.let { "${metric.label}: $it" } }
    }

    private fun told(value: Metric.MetricValue, now: Long): String? = when (value) {
        is Metric.FixedInt -> withUnit(NumberFormat.getIntegerInstance(locale).format(value.value), value.unit)
        is Metric.FixedFloat -> withUnit(
            NumberFormat.getInstance(locale).apply { minimumFractionDigits = value.minFractionDigits; maximumFractionDigits = value.maxFractionDigits }.format(value.value),
            value.unit,
        )
        is Metric.FixedText -> withUnit(value.value, value.unit)
        is Metric.FixedTime -> value.value.format(timeFormat(context, locale))
        is Metric.FixedDate -> {
            val thisYear = value.value.year == Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).year
            value.value.format((if (thisYear) ShortDate.DAY else ShortDate.YEAR).format(locale))
        }
        is Metric.TimeDifference -> value.pausedDuration?.let { DateUtils.formatElapsedTime(it.seconds) }
            ?: (value.zeroTime?.toEpochMilli() ?: value.zeroElapsedRealtime?.let { now + it - SystemClock.elapsedRealtime() })?.let { clock(it, value.isTimer, now) }
        else -> null
    }

    private fun withUnit(value: CharSequence, unit: CharSequence?): String = if (unit.isNullOrBlank()) "$value" else "$value\u00A0$unit"

    private val locale: Locale get() = context.resources.configuration.locales[0]

    private companion object {
        const val PROGRESS = NotificationCompat.EXTRA_PROGRESS
        const val PROGRESS_MAX = NotificationCompat.EXTRA_PROGRESS_MAX

        /** Of [Notification], which doesn't show it: the figures of Android 17, three of which are drawn. */
        const val METRICS = "android.metrics"
        const val SHOWN = 3

        /** What Samsung's status bar and lock screen show, since One UI 7. */
        const val SAMSUNG = "android.ongoingActivityNoti."

        /** Of [Notification], for Android 16 and later. */
        const val FLAG_PROMOTED = 0x00040000

        /** Of [Notification], which doesn't show it. */
        const val FLAG_SILENT = 0x00020000
        val KINDS = setOf(Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_STOPWATCH, Notification.CATEGORY_WORKOUT)
        val OTHER_KINDS = setOf(Notification.CATEGORY_CALL, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_ALARM)
        val OTHER_STYLES = setOf("MediaStyle", "DecoratedMediaCustomViewStyle", "CallStyle", "MessagingStyle")

        fun Bundle.says(name: String): String? = getCharSequence(name)?.toString()?.ifBlank { null }

        /** In parts of a hundred, which are all there only when it is over. */
        fun Bundle.percent(progress: String, max: String): Int? =
            getInt(max).takeIf { it > 0 }?.let { all -> (getInt(progress).coerceIn(0, all) * 100L / all).toInt() }
    }
}
