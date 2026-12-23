package club.touchtech.openmemeband.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Metric.FixedInt
import androidx.core.app.NotificationCompat.Metric.FixedText
import androidx.core.app.NotificationCompat.Metric.TimeDifference
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.ui.workouts.HeartZoneMath
import club.touchtech.openmemeband.ui.workouts.ZoneMethod
import club.touchtech.openmemeband.ui.workouts.zoneNameRes
import java.text.NumberFormat
import java.time.Duration
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/**
 * The workout running on the band, on the phone's lock screen: heart rate and its zone, time, the band's own
 * calories and its battery. It asks Android 16 to show it as a live update, and Android 17 to draw the numbers
 * side by side; elsewhere it stays an ordinary silent notification. Swiping it away keeps it away until the next
 * workout. While it is up, [BandService] uses it as its own, so the connection's notification isn't there too.
 */
internal class WorkoutNotification(private val context: Context, private val scope: CoroutineScope, private val maxHeartRate: () -> Int?) {
    /** What the notification says; the clock counts by itself, so it needs no update. */
    private data class Shown(
        val sport: Int?,
        val startedAt: Long?,
        val pausedAt: Long?,
        val lostAt: Long?,
        val heartRate: Int?,
        /** When the last pulse came, only once it is too old to show. */
        val lastPulseAt: Long?,
        val kcal: Int?,
        val battery: Int?,
        val gps: Boolean,
        /** Hours and minutes it has run, from the first hour on: with seconds they don't fit. */
        val long: Pair<Long, Int>?,
    )

    private var own: Pair<Int?, SportZones.Version?>? = null
    private val power = context.getSystemService(PowerManager::class.java)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(state: StateFlow<PhoneGps.State>, link: StateFlow<LinkState>) {
        scope.launch {
            val looks = state.map { it.running || it.lostAt != null }.distinctUntilChanged().transformLatest { on ->
                emit(Unit)
                if (on) emitAll(merge(everyHalfMinute(), screenOn()))
            }
            var posted: Shown? = null
            var postedAt = 0L
            combine(state, link, looks) { s, l, _ -> shown(s, l) }
                .distinctUntilChanged()
                .collectLatest { shown ->
                    // The band sends a pulse a second; nobody needs them all, least of all with the screen off. Counted from
                    // the last update, by the clock: a timer stands still while the phone sleeps, but each pulse wakes it.
                    if (shown != null && shown.onlyNumbersMoved(posted)) {
                        val every = if (power?.isInteractive != false) UPDATE_EVERY_MS else UPDATE_DARK_MS
                        delay(postedAt + every - SystemClock.elapsedRealtime())
                    }
                    if (shown == null) end() else show(shown)
                    posted = shown
                    postedAt = SystemClock.elapsedRealtime()
                }
        }
    }

    /** From the first hour on the time is a text, which has to be told that a minute went by. */
    private fun everyHalfMinute() = flow {
        while (true) {
            delay(MINUTE_CHECK_MS)
            emit(Unit)
        }
    }

    /** Nothing takes an old value away while the phone sleeps, so whoever lights the screen gets a fresh look. */
    private fun screenOn() = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { context.unregisterReceiver(receiver) }
    }

    /** Nothing began, stopped or went missing since [before]; that doesn't wait its turn. */
    private fun Shown.onlyNumbersMoved(before: Shown?): Boolean = before != null && (heartRate == null) == (before.heartRate == null) &&
        copy(heartRate = before.heartRate, lastPulseAt = before.lastPulseAt, kcal = before.kcal, battery = before.battery, long = before.long) == before

    private fun shown(s: PhoneGps.State, link: LinkState): Shown? {
        val now = SystemClock.elapsedRealtime()
        // Turned off by the user: there is no band to wait for.
        val off = link is LinkState.Idle || link is LinkState.Failed
        val lostAt = s.lostAt?.takeIf { !off && now - it < PhoneGps.SAME_WORKOUT_MS }
        if (!s.running && lostAt == null) return null
        val heartRate = s.heartRate?.takeIf { s.pulseAt == null || now - s.pulseAt <= PhoneGps.PULSE_OLD_MS }
        return Shown(
            s.sport, s.startedAt, s.pausedAt, lostAt,
            heartRate = heartRate,
            lastPulseAt = s.pulseAt.takeIf { heartRate == null },
            kcal = s.kcal.takeIf { lostAt == null },
            battery = (link as? LinkState.Connected)?.battery?.levelPercent,
            gps = s.active,
            long = s.startedAt?.let { Duration.ofMillis((s.pausedAt ?: lostAt ?: now) - it) }
                ?.takeIf { it.toHours() > 0 }?.let { it.toHours() to (it.toMinutes() % 60).toInt() },
        )
    }

    private fun end() {
        dismissed = false
        own = null
        _current.value = null
        NotificationManagerCompat.from(context).cancel(ID)
    }

    /** The number (from 1) and the name of the zone of [bpm]. */
    private fun zone(sport: Int?, bpm: Int): Pair<Int, String>? {
        if (own?.first != sport || own == null) {
            own = sport to sport?.let { SportZones.inForce(SportZonesStore.all(context), it, System.currentTimeMillis() / 1000) }
        }
        val mine = own?.second
        val limits = mine?.limits
        val index = if (limits != null) HeartZoneMath.zoneOf(bpm, limits) else maxHeartRate()?.let { HeartZoneMath.zoneOf(bpm, it) } ?: return null
        if (index < 0) return null
        val method = when (mine?.takeIf { limits != null }?.method) {
            SportZones.Method.RESERVE -> ZoneMethod.RESERVE
            SportZones.Method.CUSTOM -> ZoneMethod.CUSTOM
            SportZones.Method.MAX_HR, null -> ZoneMethod.MAX_HR
        }
        return index + 1 to context.getString(zoneNameRes(method, index))
    }

    private fun show(shown: Shown) {
        if (dismissed) return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.live_workout_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled() ||
            system.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        ) {
            _current.value = null
            return
        }
        val notification = build(shown)
        _current.value = notification
        try {
            NotificationManagerCompat.from(context).notify(ID, notification)
        } catch (_: SecurityException) {
            // The permission was taken back since the check.
        }
    }

    private fun build(shown: Shown): Notification {
        val zone = shown.heartRate?.let { zone(shown.sport, it) }
        // How long it has run, when that stands still; null while it counts or is unknown.
        val stoppedAt = shown.pausedAt ?: shown.lostAt
        val stopped = if (shown.startedAt != null && stoppedAt != null) Duration.ofMillis((stoppedAt - shown.startedAt).coerceAtLeast(0)) else null
        val battery = shown.battery?.let { context.getString(R.string.live_workout_battery, it) }
        val gps = if (shown.gps) context.getString(R.string.live_workout_gps) else null

        val pulse = when {
            shown.lostAt != null -> context.getString(R.string.live_workout_lost_since, clockTime(shown.lostAt))
            shown.heartRate != null -> listOfNotNull(context.getString(R.string.workouts_value_bpm, shown.heartRate), zone?.second).joinToString(" · ")
            shown.lastPulseAt != null -> context.getString(R.string.live_workout_no_pulse_since, clockTime(shown.lastPulseAt))
            else -> context.getString(R.string.live_workout_no_pulse)
        }
        val calories = shown.kcal?.let { context.getString(R.string.workouts_value_kcal, NumberFormat.getIntegerInstance().format(it)) }
        val line = listOfNotNull(pulse, calories).joinToString(" · ")
        val more = listOfNotNull(stopped?.let { context.getString(R.string.live_workout_time, clock(it)) }, battery, gps).joinToString(" · ")

        val sport = context.getString(shown.sport?.let { SportCodes.byCode(it)?.nameRes } ?: R.string.workouts_live_workout)
        val swiped = PendingIntent.getBroadcast(context, ID, Intent(context, Dismissed::class.java), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(context, ID, RouteRequest.intent(context, RouteRequest.LIVE_WORKOUT), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(
                when {
                    shown.lostAt != null -> context.getString(R.string.live_workout_title_lost, sport)
                    shown.pausedAt != null -> context.getString(R.string.live_workout_title_paused, sport)
                    else -> sport
                },
            )
            .setContentText(line)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .setDeleteIntent(swiped)
            .setRequestPromotedOngoing(true)
            // One UI shows live updates only of the apps on Samsung's own list, unless this undocumented extra is there.
            .addExtras(Bundle().apply { putBoolean(SAMSUNG_LIVE, true) })
        shown.heartRate?.let { builder.setShortCriticalText(it.toString()) }

        if (Build.VERSION.SDK_INT >= 37) {
            val metrics = metrics(shown, zone?.first, stopped)
            val style = NotificationCompat.MetricStyle()
            metrics.forEach(style::addMetric)
            builder.setStyle(style)
            // The battery is one of the numbers when there are no calories.
            // Beside the title and the app's name there is room for very little.
            val under = if (shown.kcal != null) shown.battery?.let { context.getString(R.string.live_workout_battery_short, it) } else gps
            if (under != null) builder.setSubText(under)
        } else {
            if (more.isNotEmpty()) builder.setStyle(NotificationCompat.BigTextStyle().bigText("$line\n$more"))
            if (shown.startedAt != null && stoppedAt == null) {
                builder.setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - shown.startedAt)).setUsesChronometer(true).setShowWhen(true)
            }
        }
        return builder.build()
    }

    /** At most three, which is what fits: pulse, time, and calories or else the band's battery. */
    @RequiresApi(37)
    private fun metrics(shown: Shown, zone: Int?, stopped: Duration?): List<NotificationCompat.Metric> {
        val time = when {
            shown.long != null -> FixedText(context.getString(R.string.live_workout_hours, shown.long.first, shown.long.second))
            stopped != null -> TimeDifference.forPausedStopwatch(stopped, TimeDifference.FORMAT_CHRONOMETER)
            shown.startedAt != null -> TimeDifference.forStopwatch(shown.startedAt, TimeDifference.FORMAT_CHRONOMETER)
            else -> null
        }
        return listOfNotNull(
            NotificationCompat.Metric(
                shown.heartRate?.let { FixedInt(it) } ?: FixedText(context.getString(R.string.workouts_none)),
                if (zone != null) context.getString(R.string.live_workout_zone, zone) else context.getString(R.string.workouts_live_bpm),
            ),
            time?.let { NotificationCompat.Metric(it, context.getString(R.string.live_workout_time_label)) },
            when {
                shown.kcal != null -> NotificationCompat.Metric(FixedInt(shown.kcal), context.getString(R.string.workouts_unit_kcal))
                shown.battery != null -> NotificationCompat.Metric(FixedText(context.getString(R.string.live_workout_percent, shown.battery)), context.getString(R.string.live_workout_band))
                else -> null
            },
        )
    }

    /** The time of day of a moment on [SystemClock.elapsedRealtime]. */
    private fun clockTime(at: Long): String =
        DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - at)))

    private fun clock(time: Duration): String = DateUtils.formatElapsedTime(time.seconds)

    /** The user swiped it away. */
    class Dismissed : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dismissed = true
            _current.value = null
        }
    }

    companion object {
        private const val CHANNEL = "live_workout"
        const val ID = 41360
        private const val UPDATE_EVERY_MS = 2_000L
        private const val UPDATE_DARK_MS = 5_000L
        private const val MINUTE_CHECK_MS = 30_000L

        /** Read by One UI 8.5 and 9. Its sibling "style" undoes it, so that one stays out. */
        const val SAMSUNG_LIVE = "android.ongoingActivityNoti.automation"

        @Volatile private var dismissed = false
        private val _current = MutableStateFlow<Notification?>(null)

        /** The notification as last posted; null while there is none. */
        val current: StateFlow<Notification?> = _current.asStateFlow()
    }
}
