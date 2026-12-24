package club.touchtech.openmemeband.features

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.AlarmClock
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.diagnostics.LogBook
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** An alarm of the phone's that rings now. [since] is in seconds and tells one ringing from the next; [heard] once its sound was noticed. */
data class PhoneRinging(val since: Long, val heard: Boolean = false)

/** The two buttons an alarm has, on the phone and on the wrist. */
enum class AlarmButton { OFF, SNOOZE }

/**
 * Notices when an alarm of the phone's begins and stops ringing, and presses its buttons. What counts as one is in [AlarmSigns];
 * this gives it what Android says. Never keeps or logs what a notification says, only its kind.
 */
class PhoneAlarmClock(
    private val context: Context,
    private val scope: CoroutineScope,
    /** Whether the app makes the phone ring to be found, which plays as an alarm too. */
    private val ours: () -> Boolean,
    /** What is on the phone; null while Android doesn't show it to the app. */
    private val shade: () -> List<StatusBarNotification>?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Shown(val sbn: StatusBarNotification, val note: AlarmNote)

    private val audio = context.getSystemService(AudioManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)

    private val _ringing = MutableStateFlow<PhoneRinging?>(null)
    val ringing: StateFlow<PhoneRinging?> = _ringing.asStateFlow()

    /** Null while nobody wants to know. */
    private var signs: AlarmSigns? = null

    /** The notifications that may be an alarm's, by key. */
    private val shown = HashMap<String, Shown>()

    /** Whether an app takes alarms, once asked. */
    private val clocks = HashMap<String, Boolean>()
    private var again: Job? = null
    private var rang = 0

    /** The last things seen, for the diagnostic: how each phone's clock shows an alarm is known only by looking. */
    private val seen = ArrayDeque<String>()

    private val sounds = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) = onSounds(configs, now())
    }

    private val times = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onNextAlarm()
    }

    fun start(on: Flow<Boolean>) {
        scope.launch {
            on.distinctUntilChanged().collectLatest { wanted ->
                if (!wanted) return@collectLatest
                try {
                    listen()
                    awaitCancellation()
                } finally {
                    stopListening()
                }
            }
        }
    }

    @Synchronized
    private fun listen() {
        signs = AlarmSigns()
        audio.registerAudioPlaybackCallback(sounds, Handler(Looper.getMainLooper()))
        ContextCompat.registerReceiver(context, times, IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onSounds(audio.activePlaybackConfigurations, began = null)
        onNextAlarm()
        onShade()
    }

    @Synchronized
    private fun stopListening() {
        audio.unregisterAudioPlaybackCallback(sounds)
        context.unregisterReceiver(times)
        signs = null
        shown.clear()
        _ringing.value = null
    }

    /** [began] is null for what was already playing. */
    @Synchronized
    private fun onSounds(configs: List<AudioPlaybackConfiguration>, began: Long?) {
        val signs = signs ?: return
        val on = configs.count { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM } > if (ours()) 1 else 0
        val inUse = power.isInteractive && !keyguard.isKeyguardLocked
        if (signs.sound(on, began, inUse)) saw(if (on) "an alarm sound, phone in use: $inUse" else "the alarm sound ended")
        look()
    }

    @Synchronized
    private fun onNextAlarm() {
        val signs = signs ?: return
        if (signs.nextAlarm(alarms.nextAlarmClock?.triggerTime, now())) saw("the time of an alarm")
    }

    @Synchronized
    fun onPosted(sbn: StatusBarNotification) {
        take(sbn)
        look()
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        drop(sbn.key)
        look()
    }

    /** Android shows the phone's notifications to the app, for the first time or again. One that comes while they are read waits, and is taken after. */
    @Synchronized
    fun onShade() {
        val there = shade() ?: return
        (shown.keys - there.map { it.key }.toSet()).forEach(::drop)
        there.forEach(::take)
        look()
    }

    private fun take(sbn: StatusBarNotification) {
        val signs = signs ?: return
        if (sbn.packageName == context.packageName) return
        val n = sbn.notification
        val actions = n.actions.orEmpty()
        val note = AlarmNote(
            key = sbn.key,
            postedAt = sbn.postTime,
            clock = clocks.getOrPut(sbn.packageName) { takesAlarms(sbn.packageName) },
            alarm = n.category == Notification.CATEGORY_ALARM,
            fullScreen = n.fullScreenIntent != null && n.category != Notification.CATEGORY_CALL,
            buttons = actions.mapNotNull { alarmButton(it.title) }.toSet(),
        )
        if (!note.clock && !note.alarm && !note.fullScreen) return drop(sbn.key)
        val before = shown.put(sbn.key, Shown(sbn, note))?.note
        if (before?.copy(postedAt = note.postedAt) != note) saw("a notification: ${note.kinds()}, buttons known ${note.buttons.size} of ${actions.size}")
        signs.posted(note)
    }

    private fun drop(key: String) {
        if (shown.remove(key) == null) return
        saw("the notification left")
        signs?.removed(key)
    }

    private fun takesAlarms(app: String) =
        context.packageManager.resolveActivity(Intent(AlarmClock.ACTION_SET_ALARM).setPackage(app), 0) != null

    private fun AlarmNote.kinds() = listOfNotNull("clock".takeIf { clock }, "alarm".takeIf { alarm }, "comes up".takeIf { fullScreen }).joinToString()

    @Synchronized
    private fun look() {
        val signs = signs ?: return
        val before = _ringing.value
        val ringing = signs.look(now())
        if (before == null && ringing != null) {
            rang++
            saw("rings, heard: ${ringing.heard}")
        }
        if (before != null && ringing == null) saw("over")
        _ringing.value = ringing
        again?.cancel()
        val next = signs.nextLook() ?: return
        // With the alarm quiet the phone may go to sleep, and a wait stands still then: the wrist would go on ringing.
        power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:alarm").acquire(AWAKE_MS)
        again = scope.launch {
            delay(next - now())
            look()
        }
    }

    /** Presses this button of the alarm that rings. False when the phone shows none by a name the app knows. */
    @Synchronized
    fun press(button: AlarmButton): Boolean {
        val note = signs?.withButton(button)?.let(shown::get)?.sbn?.notification ?: return false
        val action = note.actions.orEmpty().firstOrNull { alarmButton(it.title) == button }?.actionIntent ?: return false
        return runCatching { action.touch(context) }.onFailure { LogBook.w("Couldn't press the alarm's button", it) }.isSuccess
    }

    private fun saw(what: String) {
        seen += "- ${TIME.format(Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()))} $what"
        if (seen.size > MAX_SEEN) seen.removeFirst()
    }

    @Synchronized
    fun report(): List<String> =
        listOf("Phone's alarm: ${if (signs != null) "listening" else "off"}, notifications shown to the app: ${shade() != null}, rang $rang") + seen

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        const val MAX_SEEN = 20

        /** Longer than the wait for its end, and than telling the band. */
        const val AWAKE_MS = 5_000L
    }
}
