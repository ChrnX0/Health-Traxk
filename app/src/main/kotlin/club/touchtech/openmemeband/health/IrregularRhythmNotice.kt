package club.touchtech.openmemeband.health

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.showsNotices
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.today.Clock
import club.touchtech.openmemeband.ui.today.OccurrenceWords
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.json.JSONArray

/**
 * Says on the phone, and through it on the wrist, that the band noticed an irregular heart rhythm. The bands sold outside China write it
 * down and say nothing, so nobody would know before opening the page of that day. It has no switch of its own: the band only checks once
 * the user asks it to, and Android can silence the channel.
 */
internal object IrregularRhythmNotice {
    private const val CHANNEL = "irregular_rhythm"
    private const val ID = 41390

    /** The texts say this number too. */
    private const val DAYS = 7L

    private const val TOLD = "told"
    private const val SOUNDED = "sounded"

    /** When each one told began, and the last day with a sound. */
    private val file = JsonFile("irregular_rhythm.json")

    /** Whether Android shows it. */
    fun allowed(context: Context): Boolean = context.showsNotices(CHANNEL)

    /**
     * After each change of the [store]: tells what is new of the last days, each episode once. One that makes a sound goes [onWrist]
     * too, where every one buzzes. Call off the main thread.
     */
    @Synchronized
    fun check(context: Context, store: HealthStore, now: ZonedDateTime = ZonedDateTime.now(), onWrist: (id: Int, notice: Notification) -> Unit) {
        if (!allowed(context)) return
        val from = now.toLocalDate().minusDays(DAYS - 1).atStartOfDay(now.zone).toEpochSecond()
        val week = store.alerts(from, now.toEpochSecond() + 1).filter { it.kind == BandAlertKind.IRREGULAR_RHYTHM }
        val marks = file.read(context)
        val told = marks.optJSONArray(TOLD)?.let { a -> (0 until a.length()).map(a::optLong) }.orEmpty()
        // An earlier piece that comes late moves the start of an episode, so its mark is only somewhere inside.
        val news = week.filter { e -> told.none { it in e.start..e.end } }
        if (news.isEmpty()) return
        val today = now.toLocalDate().toEpochDay()
        // It is never held back, but it wakes nobody, and a day with many of them has one sound.
        val silent = PersonalAlertNotifier.quietFor(context, now.toLocalTime()) != null || marks.optLong(SOUNDED) == today
        val notice = post(context, news.last(), week.size, now.zone, silent) ?: return
        file.edit(context) {
            it.put(TOLD, JSONArray((told + news.map(AlertEpisode::start)).filter { start -> start >= from }))
            if (!silent) it.put(SOUNDED, today)
        }
        if (!silent) onWrist(ID, notice)
    }

    /** What the phone shows now, or null when it can't. */
    private fun post(context: Context, last: AlertEpisode, times: Int, zone: ZoneId, silent: Boolean): Notification? {
        val system = context.getSystemService(NotificationManager::class.java) ?: return null
        system.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.occ_rhythm), NotificationManager.IMPORTANCE_DEFAULT))
        val day = Instant.ofEpochSecond(last.start).atZone(zone).toLocalDate()
        val locale = context.resources.configuration.locales[0]
        val words = OccurrenceWords(context.resources, Clock(timeFormat(context, locale), zone))
        // The date and not "today", since it can be read on another day.
        val moment = context.getString(R.string.today_reading_at, ShortDate.WEEKDAY.format(locale).format(day), words.hours(last))
        val count = if (times > 1) " " + context.getString(R.string.occ_notice_times, context.counted(R.plurals.alerts_rules_times, times)) else ""
        val open = PendingIntent.getActivity(
            context, ID, RouteRequest.heartOn(context, day), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.occ_rhythm))
            .says(moment, whole = "$moment.$count " + context.getString(R.string.occ_rhythm_note))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(silent)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(ID, notification)
            notification
        } catch (_: SecurityException) {
            // The permission was taken back since the check.
            null
        }
    }
}
