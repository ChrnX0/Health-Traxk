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

    /** Whether the phone's own clock says itself when an alarm rings, and does what the app asks of it. */
    val speaks: Boolean get() = SamsungClock.isHere(context)

    /** Null while nobody wants to know. */
    private var signs: AlarmSigns? = null

    /** While [words] are being heard. */
    private var hearsClock = false

    /** The notifications that may be an alarm's, by key. */
    private val shown = HashMap<String, Shown>()

    /** Whether an app takes alarms, once asked. */
    private val clocks = HashMap<String, Boolean>()
    private var again: Job? = null
    private var asking: Job? = null
    private var rang = 0

    /** The last things seen, for the diagnostic: how each phone's clock shows an alarm is known only by looking. */
    private val seen = ArrayDeque<String>()

    private val sounds = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) = onSounds(configs, now())
    }

    private val times = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onNextAlarm()
    }

    /** Any app could say these things in the clock's place. All it would get is a ring on the wrist. */
    private val words = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onClock(rings = intent.action == SamsungClock.BEGINS)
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
        if (speaks) {
            val said = IntentFilter(SamsungClock.BEGINS).apply { addAction(SamsungClock.ENDS) }
            ContextCompat.registerReceiver(context, words, said, ContextCompat.RECEIVER_EXPORTED)
            hearsClock = true
        }
        onSounds(audio.activePlaybackConfigurations, began = null)
        onNextAlarm()
        onShade()
    }

    @Synchronized
    private fun stopListening() {
        audio.unregisterAudioPlaybackCallback(sounds)
        context.unregisterReceiver(times)
        if (hearsClock) context.unregisterReceiver(words)
        hearsClock = false
        asking?.cancel()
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
        if (signs.nextAlarm(alarms.nextPhoneAlarm(), now())) saw("the time of an alarm")
    }

    @Synchronized
    private fun onClock(rings: Boolean) {
        val signs = signs ?: return
        if (signs.clockSays(rings, now())) saw(if (rings) "the clock says an alarm rings" else "the clock says it stopped")
        look()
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
        if (before != null && before.since != ringing?.since) {
            asking?.cancel()
            saw("over")
        }
        if (ringing != null && ringing.since != before?.since) {
            rang++
            saw("rings, heard: ${ringing.heard}")
        }
        _ringing.value = ringing
        again?.cancel()
        val wait = (signs.nextLook() ?: return) - now()
        // With the alarm quiet the phone may go to sleep, and a wait stands still then: the wrist would go on ringing.
        if (wait < AWAKE_MS) power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:alarm").acquire(AWAKE_MS)
        again = scope.launch {
            delay(wait)
            look()
        }
    }

    /**
     * Presses this button of the alarm that rings. False when there is no way to: the phone shows none by a name the app knows, and its
     * clock takes no orders or has no snooze left.
     */
    @Synchronized
    fun press(button: AlarmButton): Boolean {
        val signs = signs?.takeIf { _ringing.value != null } ?: return false
        val note = signs.withButton(button)?.takeUnless { signs.clockRings(now()) }?.let(shown::get)?.sbn?.notification
        val action = note?.actions.orEmpty().firstOrNull { alarmButton(it.title) == button }?.actionIntent
        if (action != null) return runCatching { action.touch(context) }.onFailure { LogBook.w("Couldn't press the alarm's button", it) }.isSuccess
        if (!hearsClock) return false
        if (button == AlarmButton.SNOOZE && !ringsAgain()) {
            saw("asked for a snooze, and the clock has none left")
            return false
        }
        ask(button)
        return true
    }

    /**
     * Whether the alarm that rings can still be put off. Samsung's clock tells Android when it rings again as soon as it begins. After the
     * last snooze it doesn't, and takes "put it off" for "turn it off": nothing would wake anyone any more.
     */
    private fun ringsAgain(): Boolean {
        val next = alarms.nextPhoneAlarm() ?: return false
        return next - now() in 1..LONGEST_SNOOZE_MS
    }

    /** The clock hears it only once the alarm is on the screen, which takes a moment on a phone that slept: it is said again until that one is over. */
    private fun ask(button: AlarmButton) {
        saw("asked the clock: ${button.name.lowercase()}")
        asking?.cancel()
        asking = scope.launch {
            repeat(ASKS) {
                context.sendBroadcast(SamsungClock.touch(button))
                delay(ASK_MS)
            }
        }
    }

    private fun saw(what: String) {
        seen += "- ${TIME.format(Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()))} $what"
        if (seen.size > MAX_SEEN) seen.removeFirst()
    }

    @Synchronized
    fun report(): List<String> =
        listOf("Phone's alarm: ${if (signs != null) "listening" else "off"}, notifications shown to the app: ${shade() != null}, rang $rang, Samsung's clock: $speaks") + seen

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        const val MAX_SEEN = 20

        /** Longer than the wait for its end, and than telling the band. */
        const val AWAKE_MS = 5_000L

        /** As long as the phone is given to stop. */
        const val ASKS = 5
        const val ASK_MS = 1_000L

        /** The longest in the clock's list. One set by hand may take an hour, and that far ahead another alarm is as likely. */
        const val LONGEST_SNOOZE_MS = 30 * 60_000L
    }
}
