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
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.TypedValue
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Metric.FixedInt
import androidx.core.app.NotificationCompat.Metric.FixedText
import androidx.core.app.NotificationCompat.Metric.TimeDifference
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.PhoneWorkout
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.ui.components.NO_FIGURE
import club.touchtech.openmemeband.ui.workouts.HeartZoneMath
import club.touchtech.openmemeband.ui.workouts.ZoneMethod
import club.touchtech.openmemeband.ui.workouts.km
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
 * The workout going on, on the phone's lock screen: heart rate and its zone, time, distance, the band's own calories
 * and its battery. One begun on the phone can be paused and ended from there. It asks Android 16 to show it as a live
 * update, and Android 17 to draw the numbers side by side; elsewhere it stays an ordinary silent notification. Swiping
 * it away keeps it away until the next workout. While it is up, [BandService] uses it as its own, so the connection's
 * notification isn't there too.
 */
internal class WorkoutNotification(private val context: Context, private val scope: CoroutineScope, private val maxHeartRate: () -> Int?) {
    /** What the notification says; the clock counts by itself, so it needs no update. */
    private data class Shown(
        val sport: Int?,
        val startedAt: Long?,
        val pausedAt: Long?,
        val lostAt: Long?,
        /** Since when its time stands still; null while it counts. */
        val stoppedAt: Long?,
        val heartRate: Int?,
        /** When the last pulse came, only once it is too old to show. */
        val lastPulseAt: Long?,
        val distanceM: Int?,
        val kcal: Int?,
        val battery: Int?,
        val gps: Boolean,
        /** Hours and minutes it has run, from the first hour on: with seconds they don't fit. */
        val long: Pair<Long, Int>?,
        val byPhone: Boolean,
    )

    /** What can be pressed. The band obeys only for a workout begun on the phone. */
    private enum class Button(@StringRes val label: Int, @DrawableRes val icon: Int, val press: PhoneWorkout.() -> Unit) {
        PAUSE(R.string.live_workout_pause, R.drawable.ic_pause, PhoneWorkout::pause),
        RESUME(R.string.live_workout_resume, R.drawable.ic_play_arrow, PhoneWorkout::resume),
        FINISH(R.string.live_workout_finish, R.drawable.ic_flag, PhoneWorkout::finish),
    }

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
        copy(
            heartRate = before.heartRate, lastPulseAt = before.lastPulseAt, distanceM = before.distanceM, kcal = before.kcal,
            battery = before.battery, long = before.long,
        ) == before

    private fun shown(s: PhoneGps.State, link: LinkState): Shown? {
        val now = SystemClock.elapsedRealtime()
        val lostAt = s.lostSince(now, link)
        if (!s.running && lostAt == null) return null
        val heartRate = s.pulse(now)
        return Shown(
            s.sport, s.startedAt, s.pausedAt, lostAt, s.stoppedAt(lostAt),
            heartRate = heartRate,
            lastPulseAt = s.pulseAt.takeIf { heartRate == null },
            distanceM = s.distanceM?.takeIf { it > 0 && (lostAt == null || s.byPhone) },
            kcal = s.kcal.takeIf { lostAt == null },
            battery = (link as? LinkState.Connected)?.battery?.levelPercent,
            gps = s.active,
            long = s.startedAt?.let { Duration.ofMillis((s.stoppedAt(lostAt) ?: now) - it) }
                ?.takeIf { it.toHours() > 0 }?.let { it.toHours() to (it.toMinutes() % 60).toInt() },
            byPhone = s.byPhone,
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
        val stopped = if (shown.startedAt != null && shown.stoppedAt != null) Duration.ofMillis((shown.stoppedAt - shown.startedAt).coerceAtLeast(0)) else null
        val battery = shown.battery?.let { context.getString(R.string.live_workout_battery, it) }
        val gps = if (shown.gps) context.getString(R.string.live_workout_gps) else null

        val pulse = when {
            shown.lostAt != null -> context.getString(R.string.live_workout_lost_since, clockTime(shown.lostAt))
            shown.heartRate != null -> listOfNotNull(context.getString(R.string.workouts_value_bpm, shown.heartRate), zone?.second).joinToString("\u00A0· ")
            shown.lastPulseAt != null -> context.getString(R.string.live_workout_no_pulse_since, clockTime(shown.lastPulseAt))
            else -> context.getString(R.string.live_workout_no_pulse)
        }
        val calories = shown.kcal?.let { context.getString(R.string.workouts_value_kcal, NumberFormat.getIntegerInstance().format(it)) }
        val distance = shown.distanceM?.let { context.getString(R.string.workouts_value_km, km(it, 2)) }
        val more = listOfNotNull(stopped?.let { context.getString(R.string.live_workout_time, clock(it)) }, battery, gps).joinToString("\u00A0· ")

        val sport = context.getString(shown.sport?.let { SportCodes.byCode(it)?.nameRes } ?: R.string.workouts_live_workout)
        val state = when {
            // A pause of one of the phone's own is known, whatever the band is doing.
            shown.pausedAt != null && (shown.lostAt == null || shown.byPhone) -> context.getString(R.string.live_workout_paused)
            shown.lostAt != null -> context.getString(R.string.live_workout_lost)
            else -> null
        }
        // Three numbers side by side say it at a glance, where each of them has room for its letters.
        val numbers = Build.VERSION.SDK_INT >= 37 && letters <= LARGE && context.resources.configuration.smallestScreenWidthDp >= 360
        val room = roomForTitle(numbers)
        // What the workout is doing comes first. A name is there only if it is whole: the text says it then.
        val titles = listOfNotNull(if (state != null) "$state\u00A0· $sport" else sport, state, context.getString(R.string.workouts_live_workout))
        val title = titles.firstOrNull { width(it, LARGE) <= room } ?: titles.last()
        // Closed, it has one line for all of it: as much as is whole there, the pulse first. A number that ended in "…" would be read as another one.
        val (short, shortest) = when {
            shown.lostAt != null -> {
                val since = clockTime(shown.lostAt)
                val lost = context.getString(R.string.live_workout_lost)
                // Under a title that says it already, only the time is new.
                if (lost in title) context.getString(R.string.live_workout_since, since) to since else context.getString(R.string.live_workout_lost_since_short, since) to lost
            }
            shown.heartRate != null -> context.getString(R.string.workouts_value_bpm, shown.heartRate).let { it to it }
            else -> context.getString(R.string.live_workout_no_pulse_short) to context.getString(R.string.live_workout_no_pulse_shortest)
        }
        val lines = (listOf(pulse, short, shortest).map { listOf(it, distance, calories) } + listOf(listOf(shortest, distance), listOf(shortest)))
            .map { it.filterNotNull().joinToString("\u00A0· ") }
        val line = lines.firstOrNull { width(it) <= roomForLine } ?: lines.last()
        val swiped = PendingIntent.getBroadcast(context, ID, Intent(context, Dismissed::class.java), PendingIntent.FLAG_IMMUTABLE)
        val open = RouteRequest.onTap(context, ID, RouteRequest.LIVE_WORKOUT)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(title)
            .says(line, whole = listOf(if (sport in title) "" else sport, lines.first(), more).filter { it.isNotEmpty() }.joinToString("\n"))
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
        // Ending it takes a pause first: one touch by mistake must not be the end of it.
        val buttons = if (!shown.byPhone) emptyList() else if (shown.pausedAt == null) listOf(Button.PAUSE) else listOf(Button.RESUME, Button.FINISH)
        // Android writes a button in one line, and two of them have little of it with the largest letters on the largest zoom of the screen.
        val tight = letters > LARGE && context.resources.configuration.smallestScreenWidthDp < 360
        for (button in buttons) {
            val press = Intent(context, Pressed::class.java).setAction(button.name)
            val label = if (tight && button == Button.FINISH) R.string.live_workout_finish_short else button.label
            builder.addAction(button.icon, context.getString(label), PendingIntent.getBroadcast(context, ID, press, PendingIntent.FLAG_IMMUTABLE))
        }

        if (numbers) {
            val metrics = metrics(shown, zone?.first, stopped)
            val style = NotificationCompat.MetricStyle()
            metrics.forEach(style::addMetric)
            builder.setStyle(style)
            // The battery is one of the numbers when there is no distance and no calories.
            val under = when {
                shown.distanceM != null || shown.kcal != null -> shown.battery?.let { context.getString(R.string.live_workout_battery_short, it) }
                shown.gps -> context.getString(R.string.live_workout_gps_short)
                else -> null
            }
            // It shares the line of the title, which comes before it.
            if (under != null && width("$title\u00A0· $under", LARGE) <= room) builder.setSubText(under)
        } else {
            if (shown.startedAt != null && shown.stoppedAt == null) {
                builder.setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - shown.startedAt)).setUsesChronometer(true).setShowWhen(true)
            }
        }
        return builder.build()
    }

    /** How large the letters of Android are, 1 for the usual size. */
    private val letters: Float get() = context.resources.configuration.fontScale

    /**
     * How wide [text] is in a notification, in dp, with letters of at most [largest] times their usual size.
     * A title is measured with those of [LARGE]: larger ones may end in "…" while it is closed, and once it is opened the title has lines of its own.
     */
    private fun width(text: String, largest: Float = Float.MAX_VALUE): Float {
        val bolder = if (Build.VERSION.SDK_INT >= 31) context.resources.configuration.fontWeightAdjustment.takeIf { it != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED } ?: 0 else 0
        val screen = context.resources.displayMetrics
        val letter = Paint().apply {
            textSize = minOf(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, screen), 14.4f * largest * screen.density)
            typeface = Typeface.create(Typeface.DEFAULT, (500 + bolder).coerceIn(1, 1000), false)
        }
        return letter.measureText(text) / screen.density
    }

    /** What Android's own layouts leave for the line of a closed notification, in dp. Before Android 17 the button that opens it stands beside this line too. */
    private val roomForLine: Int get() = context.resources.configuration.smallestScreenWidthDp - if (Build.VERSION.SDK_INT >= 37) 120 else 140

    /**
     * And for its title: it shares its line with the name of the app where there are [numbers], and else with the time, which grow with the letters.
     * Since Android 17 it starts further in.
     */
    private fun roomForTitle(numbers: Boolean): Float {
        val larger = minOf(letters, LARGE) - 1
        val taken = if (numbers) 250 + 20 * larger else (if (Build.VERSION.SDK_INT >= 37) 224 else 204) + 40 * larger
        return context.resources.configuration.smallestScreenWidthDp - taken
    }

    /** At most three, which is what fits: pulse, time, and the distance, or else the calories, or else the band's battery. */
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
                shown.heartRate?.let { FixedInt(it) } ?: FixedText(NO_FIGURE),
                if (zone != null) context.getString(R.string.live_workout_zone, zone) else context.getString(R.string.workouts_live_bpm),
            ),
            time?.let { NotificationCompat.Metric(it, context.getString(R.string.live_workout_time_label)) },
            when {
                shown.distanceM != null -> NotificationCompat.Metric(FixedText(km(shown.distanceM, 2)), context.getString(R.string.workouts_unit_km))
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

    /** One of its buttons was pressed. */
    class Pressed : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Button.entries.find { it.name == intent.action }?.press?.invoke(context.features.health.phone)
        }
    }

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

        /** The largest letters with which all that is on a closed notification has to be whole, as for the other ones: see [says]. */
        private const val LARGE = 1.3f

        /** Read by One UI 8.5 and 9. Its sibling "style" undoes it, so that one stays out. */
        const val SAMSUNG_LIVE = "android.ongoingActivityNoti.automation"

        @Volatile private var dismissed = false
        private val _current = MutableStateFlow<Notification?>(null)

        /** The notification as last posted; null while there is none. */
        val current: StateFlow<Notification?> = _current.asStateFlow()
    }
}
