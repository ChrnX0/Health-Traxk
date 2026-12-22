package club.touchtech.openmemeband.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.ui.workouts.HeartZoneMath
import club.touchtech.openmemeband.ui.workouts.ZoneMethod
import club.touchtech.openmemeband.ui.workouts.zoneNameRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The workout running on the band, on the phone's lock screen: heart rate, its zone and the time. It asks
 * Android 16 to show it as a live update; where the phone doesn't, it stays an ordinary silent notification.
 * Swiping it away keeps it away until the next workout.
 */
internal class WorkoutNotification(private val context: Context, private val scope: CoroutineScope, private val maxHeartRate: () -> Int?) {
    /** What the notification says; the clock counts by itself, so it needs no update. */
    private data class Shown(val sport: Int?, val startedAt: Long?, val pausedAt: Long?, val heartRate: Int?)

    private var own: Pair<Int?, SportZones.Version?>? = null

    fun start(state: StateFlow<PhoneGps.State>) {
        scope.launch {
            state.map { s -> if (s.running) Shown(s.sport, s.startedAt, s.pausedAt, s.heartRate?.takeIf { it > 0 }) else null }
                .distinctUntilChanged()
                .conflate()
                .collect { shown ->
                    if (shown == null) end() else show(shown)
                    // The band sends a pulse a second; the lock screen doesn't need them all.
                    delay(UPDATE_EVERY_MS)
                }
        }
    }

    private fun end() {
        dismissed = false
        own = null
        NotificationManagerCompat.from(context).cancel(ID)
    }

    private fun zone(sport: Int?, bpm: Int): String? {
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
        return context.getString(zoneNameRes(method, index))
    }

    private fun show(shown: Shown) {
        if (dismissed) return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.live_workout_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val pulse = shown.heartRate?.let { context.getString(R.string.workouts_value_bpm, it) }
        val text = when {
            shown.pausedAt != null -> context.getString(R.string.live_workout_paused)
            pulse == null -> context.getString(R.string.live_workout_no_pulse)
            else -> listOfNotNull(pulse, zone(shown.sport, shown.heartRate)).joinToString(" · ")
        }
        val open = PendingIntent.getActivity(
            context, ID, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val swiped = PendingIntent.getBroadcast(context, ID, Intent(context, Dismissed::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(shown.sport?.let { SportCodes.byCode(it)?.nameRes } ?: R.string.workouts_live_workout))
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .setDeleteIntent(swiped)
            .setRequestPromotedOngoing(true)
        if (shown.pausedAt == null) shown.heartRate?.let { builder.setShortCriticalText(it.toString()) }
        if (shown.startedAt != null && shown.pausedAt == null) {
            builder.setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - shown.startedAt)).setUsesChronometer(true).setShowWhen(true)
        } else {
            builder.setShowWhen(false)
        }
        try {
            NotificationManagerCompat.from(context).notify(ID, builder.build())
        } catch (_: SecurityException) {
            // The permission was taken back since the check.
        }
    }

    /** The user swiped it away. */
    class Dismissed : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dismissed = true
        }
    }

    private companion object {
        const val CHANNEL = "live_workout"
        const val ID = 41360
        const val UPDATE_EVERY_MS = 2_000L

        @Volatile var dismissed = false
    }
}
