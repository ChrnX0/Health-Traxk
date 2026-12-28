package club.touchtech.openmemeband.features

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.LiveWords
import club.touchtech.openmemeband.ui.today.dateTimeText
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId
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
        val extras = listOfNotNull(NotificationCompat.getShortCriticalText(n)?.ifBlank { null }, clock(n, now))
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
        return known || sounds || NotificationCompat.isRequestPromotedOngoing(n) || NotificationCompat.getUsesChronometer(n) || n.category in KINDS
    }

    /** Where a clock that runs began, or when it ends. The wrist can't make it run, so it is told the hour. */
    private fun clock(n: Notification, now: Long): String? {
        val at = n.`when`
        val down = n.extras.getBoolean(NotificationCompat.EXTRA_CHRONOMETER_COUNT_DOWN)
        if (!NotificationCompat.getUsesChronometer(n) || at == 0L || at > now != down) return null
        return context.getString(if (down) R.string.live_until else R.string.live_since, hour(at, now))
    }

    private fun hour(at: Long, now: Long): String =
        if (abs(at - now) < DateUtils.DAY_IN_MILLIS) {
            Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(timeFormat(context, context.resources.configuration.locales[0]))
        } else {
            dateTimeText(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
        }

    private companion object {
        const val PROGRESS = NotificationCompat.EXTRA_PROGRESS
        const val PROGRESS_MAX = NotificationCompat.EXTRA_PROGRESS_MAX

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
