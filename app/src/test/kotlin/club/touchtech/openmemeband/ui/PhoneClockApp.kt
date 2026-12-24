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

/**
 * The clock app of the phone. While an alarm rings it plays a sound and has a notification with its two buttons, as Android's own
 * clock does; what Samsung's shows is not known. The buttons do what they say.
 */
class PhoneClockApp(private val app: Application) {
    enum class Button(val label: String) { OFF("Dispensar"), SNOOZE("Adiar") }

    var rings = false
        private set

    /** What its alarms were ended with, oldest first. */
    val pressed = mutableListOf<Button>()

    /** False for an alarm that goes on whatever is pressed. */
    var obeys = true

    private var listener: BandNotificationListener? = null
    private var alarm: StatusBarNotification? = null

    init {
        val screen = ComponentName(CLOCK, "$CLOCK.Alarms")
        shadowOf(app.packageManager).addActivityIfNotPresent(screen)
        shadowOf(app.packageManager).addIntentFilterForActivity(screen, IntentFilter(AlarmClock.ACTION_SET_ALARM).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        Button.entries.forEach { button ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    pressed += button
                    if (obeys) stop()
                }
            }
            ContextCompat.registerReceiver(app, receiver, IntentFilter(button.name), ContextCompat.RECEIVER_NOT_EXPORTED)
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
    fun setFor(at: Long) {
        val rings = PendingIntent.getBroadcast(app, 9, Intent("rings").setPackage(CLOCK), PendingIntent.FLAG_IMMUTABLE)
        app.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(at, null), rings)
        app.sendBroadcast(Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        shadowOf(Looper.getMainLooper()).idle() // heard long before it rings
    }

    /** Without [aloud] the phone only vibrates. */
    fun ring(aloud: Boolean = true) {
        rings = true
        if (aloud) plays(AudioAttributes.USAGE_ALARM)
        val sbn = notification().also { alarm = it }
        listener?.let {
            shadowOf(it).addActiveNotification(sbn)
            it.onNotificationPosted(sbn)
        }
    }

    /** Stopped, on the phone or by one of its buttons. */
    fun stop() {
        rings = false
        plays()
        val sbn = alarm ?: return
        alarm = null
        listener?.let {
            it.cancelNotification(sbn.key)
            it.onNotificationRemoved(sbn)
        }
    }

    /** What the phone plays from now on, whichever app it is. */
    fun plays(vararg usages: Int) = shadowOf(app.getSystemService(AudioManager::class.java))
        .setActivePlaybackConfigurationsFor(usages.map { AudioAttributes.Builder().setUsage(it).build() }, true)

    @Suppress("DEPRECATION") // the only public constructor
    private fun notification(): StatusBarNotification {
        val screen = PendingIntent.getActivity(app, 0, Intent("alarm").setPackage(CLOCK), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(app, "alarms").setContentTitle("Consulta com a Dra. Ana").setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(screen, true).setOngoing(true)
        for (button in listOf(Button.SNOOZE, Button.OFF)) {
            val touch = PendingIntent.getBroadcast(app, button.ordinal, Intent(button.name).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
            n.addAction(Notification.Action.Builder(null, button.label, touch).build())
        }
        return StatusBarNotification(CLOCK, CLOCK, 1, null, 1000, 0, 0, n.build(), Process.myUserHandle(), System.currentTimeMillis())
    }

    private companion object {
        const val CLOCK = "com.sec.android.app.clockpackage"
    }
}
