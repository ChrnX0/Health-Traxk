package club.touchtech.openmemeband.sounds

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.health.ListeningEnd
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.SoundNight
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds

/** The notifications of the night's listening: the one that Android asks for while it goes on, and how it went once it is over. */
internal object ListeningNotices {
    private const val CHANNEL = "night_sounds"
    const val LISTENING = 41430
    private const val OVER = 41431

    /** Shown for as long as it goes on. Its button stops it. */
    fun listening(context: Context, since: Long): Notification = builder(context, LISTENING)
        .setContentTitle(context.getString(R.string.sounds_listening))
        .says(context.getString(R.string.sounds_listening_sub, clock(context, since)))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0, context.getString(R.string.sounds_stop_short), PendingIntent.getService(context, LISTENING, ListeningService.stopping(context), PendingIntent.FLAG_IMMUTABLE))
        .build()

    /** What was told of the night before is old news by now. */
    fun begun(context: Context) = NotificationManagerCompat.from(context).cancel(OVER)

    /** It stopped by itself: why, and what was heard until then. */
    fun over(context: Context, night: HeardNight) {
        val why = when (night.why) {
            ListeningEnd.LONG -> context.getString(R.string.sounds_over_long)
            ListeningEnd.BATTERY -> context.getString(R.string.sounds_over_battery, NightListening.LOW_PERCENT)
            ListeningEnd.MICROPHONE -> context.getString(R.string.sounds_over_microphone)
            ListeningEnd.CUT -> context.getString(R.string.sounds_over_cut)
            ListeningEnd.UP, ListeningEnd.ASKED -> null
        }
        val title = if (why == null) R.string.sounds_over_up else R.string.sounds_over_early
        show(context, context.getString(title), listOfNotNull(why, told(context, night.minutes)).joinToString(" "))
    }

    /** Android doesn't let the app begin: the page says what is missing and asks for it. */
    fun refused(context: Context) = show(context, context.getString(R.string.sounds_refused), context.getString(R.string.sounds_refused_sub), again = false)

    /** Begins to listen from a notification, without opening the app. Null while the microphone isn't the app's to use: only a page can ask for it. */
    fun start(context: Context): PendingIntent? =
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) null
        else PendingIntent.getForegroundService(context, OVER, ListeningService.starting(context), PendingIntent.FLAG_IMMUTABLE)

    private fun told(context: Context, minutes: List<HeardMinute>): String? {
        val from = clock(context, minutes.firstOrNull()?.at ?: return null)
        val to = clock(context, minutes.last().at + HeardMinute.SECONDS)
        val snored = SoundNight(minutes).snored.milliseconds.inWholeMinutes.toInt()
        return if (snored == 0) context.getString(R.string.sounds_told_none, from, to) else context.getString(R.string.sounds_told, from, to, formatMinutes(snored))
    }

    private fun show(context: Context, title: String, text: String, again: Boolean = true) {
        val notification = builder(context, OVER).setContentTitle(title).says(text).setAutoCancel(true)
            .apply { if (again) start(context)?.let { addAction(0, context.getString(R.string.sounds_again), it) } }.build()
        try {
            NotificationManagerCompat.from(context).notify(OVER, notification)
        } catch (_: SecurityException) {
            // Notifications aren't allowed. The page tells it too.
        }
    }

    private fun builder(context: Context, id: Int): NotificationCompat.Builder {
        // Without a sound: whoever it is for sleeps.
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.sounds_title), NotificationManager.IMPORTANCE_LOW)
                .apply { description = context.getString(R.string.sounds_channel); setShowBadge(false) },
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentIntent(RouteRequest.onTap(context, id, RouteRequest.NIGHT_SOUNDS))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
    }

    private fun clock(context: Context, at: Long): String =
        timeFormat(context, context.resources.configuration.locales[0]).withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(at))
}
