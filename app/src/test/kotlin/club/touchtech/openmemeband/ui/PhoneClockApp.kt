package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Looper
import android.os.Process
import android.provider.AlarmClock
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.features.BandNotificationListener
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The clock app of the phone. While an alarm rings it plays a sound, shows it as [kind] does, and does what its two buttons say. */
class PhoneClockApp(private val app: Application, private val kind: Kind = Kind.ANDROID) {
    enum class Kind(val app: String) {
        /** Android's own: the notification comes up by itself and has both buttons. */
        ANDROID("com.google.android.deskclock"),

        /**
         * Samsung's 12.6.06.2, as read in its program: the notification says nothing and has no buttons. Its page on the screen tells
         * every app when it opens and closes, and hears two messages from any of them.
         */
        SAMSUNG("com.sec.android.app.clockpackage"),
    }

    enum class Button(val label: String, val message: String) { OFF("Dispensar", "AlarmStopAlert"), SNOOZE("Adiar", "AlarmSnooze") }

    var rings = false
        private set

    /** What its alarms were ended with, oldest first. */
    val pressed = mutableListOf<Button>()

    /** False for an alarm that goes on whatever is pressed. */
    var obeys = true

    /** How many times an alarm can still be put off. One that can't be any more shows no button for it. */
    var snoozesLeft = 3

    /** False while the phone wakes up: it rings already, and its page isn't on the screen yet. Only of Samsung's. */
    var pageOpens = true

    private var pageOpen = false
    private var listener: BandNotificationListener? = null
    private var alarm: StatusBarNotification? = null

    init {
        val screen = ComponentName(kind.app, "${kind.app}.Alarms")
        shadowOf(app.packageManager).addActivityIfNotPresent(screen)
        shadowOf(app.packageManager).addIntentFilterForActivity(screen, IntentFilter(AlarmClock.ACTION_SET_ALARM).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        Button.entries.forEach { button ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (kind == Kind.SAMSUNG && !pageOpen) return
                    pressed += button
                    if (obeys) end(button)
                }
            }
            ContextCompat.registerReceiver(app, receiver, IntentFilter(if (kind == Kind.SAMSUNG) button.message else button.name), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    /** Android lets the app see the notifications there are, as it does each time the app starts. */
    fun letAppSee() {
        hide()
        listener = Robolectric.setupService(BandNotificationListener::class.java).also { l ->
            alarm?.let { shadowOf(l).addActiveNotification(it) }
            l.onListenerConnected()
        }
    }

    fun hide() {
        listener?.onListenerDisconnected()
        listener = null
    }

    /** Sets an alarm for [at], which Android tells to any app. */
    fun setFor(at: Long) = next(at, PendingIntent.getActivity(app, 10, Intent("alarms").setPackage(kind.app), PendingIntent.FLAG_IMMUTABLE))

    /** Asks Android for a moment that is no alarm, as Samsung's does for the time to go to bed: a touch on it opens nothing. */
    fun remindsAt(at: Long) = next(at, PendingIntent.getBroadcast(app, 11, Intent("bedtime").setPackage(kind.app), PendingIntent.FLAG_IMMUTABLE))

    private fun next(at: Long, show: PendingIntent) {
        val rings = PendingIntent.getBroadcast(app, 9, Intent("rings").setPackage(kind.app), PendingIntent.FLAG_IMMUTABLE)
        shadowOf(show).setCreatorPackage(kind.app)
        app.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(at, show), rings)
        app.sendBroadcast(Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        shadowOf(Looper.getMainLooper()).idle() // heard long before it rings
    }

    /** Without [aloud] the phone only vibrates. */
    fun ring(aloud: Boolean = true) {
        rings = true
        // Samsung's tells Android when it rings again as soon as it begins, and tomorrow's time when it can't be put off.
        if (kind == Kind.SAMSUNG) setFor(System.currentTimeMillis() + if (snoozesLeft > 0) SNOOZE_MS else DAY_MS)
        if (aloud) plays(AudioAttributes.USAGE_ALARM)
        show(if (kind == Kind.SAMSUNG) notification(1, emptyList()) else androids())
        if (kind == Kind.SAMSUNG && pageOpens) openPage()
    }

    /** It comes to the screen, for the first time or after something else was there. */
    fun openPage() {
        pageOpen = true
        says("ALARM_STARTED_IN_ALERT")
    }

    /** Stopped, on the phone or by one of its buttons. */
    fun stop() = end(Button.OFF)

    private fun end(button: Button) {
        rings = false
        if (pageOpen) says("ALARM_STOPPED_IN_ALERT")
        pageOpen = false
        plays()
        // With none left Samsung's takes "put it off" for "turn it off".
        val putOff = button == Button.SNOOZE && snoozesLeft > 0
        if (putOff) snoozesLeft--
        show(if (kind == Kind.SAMSUNG && putOff) notification(2, listOf(Button.OFF)) else null)
    }

    private fun says(word: String) = app.sendBroadcast(Intent("com.samsung.sec.android.clockpackage.alarm.$word"))

    /** What the phone plays from now on, whichever app it is. */
    fun plays(vararg usages: Int) = shadowOf(app.getSystemService(AudioManager::class.java))
        .setActivePlaybackConfigurationsFor(usages.map { AudioAttributes.Builder().setUsage(it).build() }, true)

    /** Shows this and takes away what was there. */
    private fun show(sbn: StatusBarNotification?) {
        val before = alarm
        alarm = sbn
        val sees = listener ?: return
        if (before != null && before.key != sbn?.key) {
            sees.cancelNotification(before.key)
            sees.onNotificationRemoved(before)
        }
        if (sbn != null) {
            shadowOf(sees).addActiveNotification(sbn)
            sees.onNotificationPosted(sbn)
        }
    }

    private fun androids() = notification(1, listOfNotNull(Button.SNOOZE.takeIf { snoozesLeft > 0 }, Button.OFF)) {
        setFullScreenIntent(PendingIntent.getActivity(app, 0, Intent("alarm").setPackage(kind.app), PendingIntent.FLAG_IMMUTABLE), true)
    }

    @Suppress("DEPRECATION") // the only public constructor
    private fun notification(id: Int, buttons: List<Button>, more: Notification.Builder.() -> Unit = {}): StatusBarNotification {
        val n = Notification.Builder(app, "alarms").setContentTitle("Consulta com a Dra. Ana").setCategory(Notification.CATEGORY_ALARM).setOngoing(true).apply(more)
        for (button in buttons) {
            val touch = PendingIntent.getBroadcast(app, button.ordinal, Intent(button.name).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
            n.addAction(Notification.Action.Builder(null, button.label, touch).build())
        }
        return StatusBarNotification(kind.app, kind.app, id, null, 1000, 0, 0, n.build(), Process.myUserHandle(), System.currentTimeMillis())
    }

    private companion object {
        const val SNOOZE_MS = 5 * 60_000L
        const val DAY_MS = 24 * 3_600_000L
    }
}
