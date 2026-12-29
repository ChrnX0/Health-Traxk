package club.touchtech.openmemeband.features

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.rules.Elapsed
import club.touchtech.openmemeband.says
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Find band (make it vibrate), find phone (ring loudly when the band asks), and the band's
 * "mute phone" toggle.
 */
class FindAndSilent(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val settings: () -> FeatureState,
) {
    private val _findingBand = MutableStateFlow(false)
    val findingBand: StateFlow<Boolean> = _findingBand.asStateFlow()

    private val _phoneRinging = MutableStateFlow(false)
    val phoneRinging: StateFlow<Boolean> = _phoneRinging.asStateFlow()

    private var player: MediaPlayer? = null

    /** How loud the alarm was before the phone rang at its loudest. Written down before it is raised: Android may close the app while it rings. */
    private val kept = context.getSharedPreferences("find_phone", Context.MODE_PRIVATE)
    private var ringTimeout: Job? = null
    private var bandTimeout: Job? = null

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stopRinging(tellBand = true)
    }

    fun start() {
        createChannel()
        if (kept.contains(ALARM)) {
            LogBook.i("Finding phone: the app was closed while it rang")
            lowerAlarm(unlessTouched = true)
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
        runCatching {
            ContextCompat.registerReceiver(context, stopReceiver, IntentFilter(ACTION_FOUND_PHONE), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    fun findBand(start: Boolean): Boolean {
        val ok = connection.send(Alerts.findBand(start), if (start) "find band" else "stop finding band")
        _findingBand.value = start && ok
        bandTimeout?.cancel()
        if (start && ok) {
            bandTimeout = scope.launch {
                delay(FIND_BAND_UI_TIMEOUT_MS)
                _findingBand.value = false
            }
        }
        return ok
    }

    fun onBand(event: Incoming) {
        when (event) {
            Incoming.BandFound -> {
                _findingBand.value = false
                LogBook.i("Band found (stopped on the band)")
            }
            is Incoming.FindPhone -> if (event.start) startRinging() else stopRinging(tellBand = false)
            Incoming.SilentModeQuery -> sendSilentMode(force = true)
            is Incoming.SilentModeSet -> applySilentMode(event.silent)
            else -> Unit
        }
    }

    /** Pushes the phone's ringer state; called on the band's query and when the ringer changes. */
    @Synchronized
    fun sendSilentMode(force: Boolean = false) {
        val audio = context.getSystemService(AudioManager::class.java)
        val silent = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        val now = System.currentTimeMillis()
        // Our own ringer change also fires the system broadcast; don't tell the band twice.
        if (!force && silent == lastSilentSent && Elapsed.within(now, lastSilentAt, SILENT_DEDUPE_MS)) return
        if (connection.send(Alerts.phoneSilentMode(silent), "phone silent=$silent")) {
            lastSilentSent = silent
            lastSilentAt = now
        }
    }

    private var lastSilentSent: Boolean? = null
    private var lastSilentAt = 0L

    private fun applySilentMode(silent: Boolean) {
        if (!settings().silentSyncOn) return LogBook.i("Band asked to ${if (silent) "mute" else "unmute"} the phone; sync is off")
        val audio = context.getSystemService(AudioManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val target = when {
            !silent -> AudioManager.RINGER_MODE_NORMAL
            notifications.isNotificationPolicyAccessGranted -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_VIBRATE
        }
        runCatching { audio.ringerMode = target }
            .onSuccess { LogBook.i("Phone ringer set to $target from the band") }
            .onFailure { LogBook.w("Couldn't change the ringer", it) }
        sendSilentMode()
    }

    @Synchronized
    private fun startRinging() {
        if (!settings().findPhoneOn) return LogBook.i("Band asked to find the phone; find phone is off")
        if (_phoneRinging.value) return
        LogBook.i("Finding phone: ringing")
        // Before the first sound, which plays as an alarm: PhoneAlarmClock would take it for the phone's.
        _phoneRinging.value = true
        raiseAlarm()
        player = ringSounds(context).firstNotNullOfOrNull(::play)
        runCatching { context.vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0)) }
        showNotification()
        ringTimeout = scope.launch {
            delay(FIND_PHONE_TIMEOUT_MS)
            stopRinging(tellBand = true)
        }
    }

    private fun play(uri: Uri): MediaPlayer? {
        val player = MediaPlayer()
        return runCatching {
            player.apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure {
            LogBook.w("Couldn't play a ringtone (${it.javaClass.simpleName})")
            player.release()
        }.getOrNull()
    }

    @Synchronized
    fun stopRinging(tellBand: Boolean) {
        if (!_phoneRinging.value) return
        ringTimeout?.cancel()
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { context.vibrator().cancel() }
        lowerAlarm()
        _phoneRinging.value = false
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        LogBook.i("Finding phone: stopped${if (tellBand) " on the phone" else " on the band"}")
        if (tellBand) connection.send(Alerts.findPhoneStopped(), "found phone")
    }

    @SuppressLint("ApplySharedPref") // the app may be closed at any moment after this
    private fun raiseAlarm() {
        val audio = context.getSystemService(AudioManager::class.java)
        runCatching {
            kept.edit().putInt(ALARM, audio.getStreamVolume(AudioManager.STREAM_ALARM)).commit()
            audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        }
    }

    /** [unlessTouched]: some time went by, and whoever changed it meanwhile wants it as it is. */
    private fun lowerAlarm(unlessTouched: Boolean = false) {
        val before = kept.getInt(ALARM, -1)
        if (before < 0) return
        val audio = context.getSystemService(AudioManager::class.java)
        val loudest = audio.getStreamVolume(AudioManager.STREAM_ALARM) == audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        if (loudest || !unlessTouched) runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, before, 0) }
        kept.edit().remove(ALARM).apply()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.find_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.find_channel_desc)
            setSound(null, null) // we play the sound ourselves on the alarm stream
            enableVibration(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun showNotification() {
        val stop = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_FOUND_PHONE).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val open = RouteRequest.onTap(context, NOTIFICATION_ID)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.find_phone_title))
            .says(
                context.getString(
                    if (context.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) {
                        R.string.band_find_phone_silent
                    } else {
                        R.string.find_phone_text
                    },
                ),
            )
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .setCategory(Notification.CATEGORY_ALARM)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.find_phone_found), stop).build())
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification) }
    }

    fun report(): List<String> {
        val nm = context.getSystemService(NotificationManager::class.java)
        return listOf(
            "Find phone on: ${settings().findPhoneOn}; notifications allowed: ${nm.areNotificationsEnabled()}",
            "Silent sync on: ${settings().silentSyncOn}; DND access: ${nm.isNotificationPolicyAccessGranted}",
        )
    }

    private companion object {
        const val CHANNEL_ID = "find_phone"
        const val NOTIFICATION_ID = 20
        const val ALARM = "alarm"
        const val ACTION_FOUND_PHONE = "club.touchtech.openmemeband.FOUND_PHONE"
        const val FIND_PHONE_TIMEOUT_MS = 60_000L
        const val FIND_BAND_UI_TIMEOUT_MS = 30_000L
        const val SILENT_DEDUPE_MS = 3_000L
    }
}

/** What can ring to find the phone, best first: a kind of sound the user set to "None" is skipped, for it plays as silence. */
internal fun ringSounds(context: Context): Sequence<Uri> = sequence {
    for (type in listOf(RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_NOTIFICATION)) {
        if (RingtoneManager.getActualDefaultRingtoneUri(context, type) != null) yield(RingtoneManager.getDefaultUri(type))
    }
    // All three on "None": the first alarm sound the phone came with.
    runCatching {
        RingtoneManager(context).run {
            setType(RingtoneManager.TYPE_ALARM)
            if (cursor.moveToFirst()) getRingtoneUri(0) else null
        }
    }.getOrNull()?.let { yield(it) }
}

/** The phone's own motor. */
internal fun Context.vibrator(): Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    getSystemService(VibratorManager::class.java).defaultVibrator
} else {
    @Suppress("DEPRECATION")
    getSystemService(Vibrator::class.java)
}

/**
 * Shakes the phone for whoever isn't looking at it. As an alarm: it is felt with the sound off and with touches that don't shake, and of an app that isn't seen
 * Android lets nothing less through.
 */
internal fun Context.shake(rhythm: VibrationEffect) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        vibrator().vibrate(rhythm, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
    } else {
        @Suppress("DEPRECATION")
        vibrator().vibrate(rhythm, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
    }
}
