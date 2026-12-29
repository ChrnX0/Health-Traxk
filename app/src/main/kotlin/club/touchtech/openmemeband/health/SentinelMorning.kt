package club.touchtech.openmemeband.health

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.res.Resources
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightSentinel
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.discoveries.amount
import club.touchtech.openmemeband.ui.discoveries.metricName
import club.touchtech.openmemeband.ui.today.startOfRange
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * What that night had far from usual, one line for each signal and the furthest first, and then the time asleep where it was unusual too: a short night
 * by itself puts the body under strain. The same on the notice and on the page.
 */
internal fun NightSentinel.Night.words(resources: Resources, history: NightHistory): List<String> {
    fun line(metric: NightMetric, value: String, usual: String) = resources.getString(R.string.disc_sentinel_signal, resources.metricName(metric), value, usual)
    val moved = signals.map {
        val value = resources.amount(it.metric, it.value)
        line(it.metric, value, startOfRange(resources.amount(it.metric, it.usual.value), value))
    }
    val sleep = NightMetric.SLEEP_MINUTES
    val asleep = history.reading(sleep, day)?.value
    val usual = history.usual(sleep, day)
    val slept = if (asleep == null || usual == null || usual.position(asleep) == PersonalRange.Position.WITHIN) {
        null
    } else {
        line(sleep, resources.amount(sleep, asleep), resources.onDays(resources.amount(sleep, usual.typical.value), usual.of))
    }
    return moved + listOfNotNull(slept)
}

/** With the largest letters the ten lines that Android shows of a notice have room for this many of the [words], and with one less for how to take the day too. */
private const val MOST_LINES = 4

/** The whole notice. Where the sleep has no room any more it takes the place of the signal that is the least far off: the page has them all. */
private fun NightSentinel.Night.told(resources: Resources, history: NightHistory): String {
    val lines = words(resources, history)
    val shown = if (lines.size > MOST_LINES) lines.take(MOST_LINES - 1) + lines.last() else lines
    return (if (shown.size < MOST_LINES) shown + resources.getString(R.string.sentinel_morning_ending) else shown).joinToString("\n")
}

/**
 * The sentinel's warning on the morning itself. Off until the user turns it on. It says what moved and by how much, never what it might be,
 * and nothing at all to somebody who already said to be ill.
 */
internal object SentinelMorning {
    private const val PREFS = "sentinel_morning"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST = "last_day"
    private const val CHANNEL = "sentinel_morning"
    private const val ID = 41380

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) = prefs(context).edit { putBoolean(KEY_ENABLED, on) }

    /**
     * After each sync with data, which goes on all night: it waits for the quiet hours and for the night to be over.
     * Reads three months of nights, so at most until the day's warning was given.
     */
    fun check(context: Context, store: HealthStore) {
        if (!enabled(context) || !WristClock.allowed(context)) return
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        if (prefs(context).getLong(KEY_LAST, Long.MIN_VALUE) == today.toEpochDay()) return
        if (PersonalAlertNotifier.quietFor(context, LocalTime.now(zone)) != null || !store.nightIsOver(today, zone)) return
        val history = DiscoveryHistory.read(context, store, today.minusDays(NightSentinel.MORNING_DAYS.toLong()), today, zone)
        // Marked on the eve: today's diary is mostly written later than this.
        if ((today.toEpochDay() - 1..today.toEpochDay()).any { history.tags[it]?.get(SleepDiaryStore.Factor.ILLNESS.key) == true }) return
        val alert = NightSentinel.morning(NightSentinel.replay(history.readings, history.unusual), today.toEpochDay()) ?: return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.sentinel_morning_title), NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(if (alert.nights.size > 1) R.string.sentinel_morning_heading_two else R.string.sentinel_morning_heading))
            .says(alert.nights.last().told(context.resources, history))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(RouteRequest.onTap(context, ID, RouteRequest.DISCOVERIES))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID, notification)
            prefs(context).edit { putLong(KEY_LAST, today.toEpochDay()) }
        } catch (_: SecurityException) {
            // The permission was taken back since the check.
        }
    }
}
