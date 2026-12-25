package club.touchtech.openmemeband.data

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import org.robolectric.Shadows.shadowOf

/**
 * An app that people call each other with. For Android its call is only a notice, made here as WhatsApp's was seen on a Galaxy S24
 * Ultra (github.com/ThoreKoritzius/fitbit-air, pull request 79): always number 23, in the style of a call, not to be swiped away, the
 * summary of a group, and with a page for the whole screen.
 */
class CallingApp(private val app: Application, private val pkg: String = "com.whatsapp", private val label: String = "WhatsApp") {
    enum class Button { ANSWER, DECLINE }

    /** Who is calling. */
    var ringing: String? = null
        private set

    /** Whom the user is talking to. */
    var onTheLine: String? = null
        private set

    /** What was pressed on its notice, by whoever it was. */
    val pressed = mutableListOf<Button>()

    /** False for an app that does nothing when its buttons are pressed. */
    var obeys = true

    /** To answer opens its page, which takes the call, where others are only told. */
    var answersOnItsPage = false

    /** False for an app of before Android 12: its notice doesn't say in which way it is a call, nor which button does what. */
    var styled = true

    /** Nothing but its style says that the notice is of a call: no category, and it can be swiped away like any other. */
    var plain = false

    /** How long ago its notice came up, in milliseconds. */
    var age = 0L

    /** It has Android know of its calls: that the phone rings, and not who calls nor that the call is an app's. */
    var tellsAndroid = false

    /** What it has in the shade. */
    var notice: StatusBarNotification? = null
        private set

    /** Android tells who listens that this notice is there now, or no longer. */
    var tells: (StatusBarNotification, there: Boolean) -> Unit = { _, _ -> }

    init {
        shadowOf(app.packageManager).installPackage(
            PackageInfo().apply { packageName = pkg; applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label } },
        )
        Button.entries.forEach { button ->
            val receiver = object : OtherApp() {
                override fun onReceive(context: Context, intent: Intent) {
                    pressed += button
                    if (obeys) if (button == Button.ANSWER) answer() else giveUp()
                }
            }
            ContextCompat.registerReceiver(app, receiver, IntentFilter(action(button)), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    private fun action(button: Button) = "$pkg.$button"

    /** The page that answers, once it was opened: [action] of the intent that opens it. */
    val page = "$pkg.PAGE"

    fun ring(who: String) {
        ringing = who
        if (tellsAndroid) ShadowPhoneCalls.ringForAnApp()
        show()
    }

    /** Says again what is there, as many apps do each second. */
    fun show() = post(if (ringing != null) incoming(ringing!!) else ongoing(onTheLine!!))

    /** Taken here, or on its own page. */
    fun answer() {
        val who = ringing ?: return
        onTheLine = who
        ringing = null
        if (tellsAndroid) ShadowPhoneCalls.answer()
        post(ongoing(who))
    }

    /** Whoever called gives up, or the call is turned down here. */
    fun giveUp() {
        if (ringing == null) return
        ringing = null
        if (tellsAndroid) ShadowPhoneCalls.turnDown()
        take()
    }

    fun hangUp() {
        if (onTheLine == null) return
        onTheLine = null
        if (tellsAndroid) ShadowPhoneCalls.hangUp()
        take()
    }

    private fun incoming(who: String) = build {
        setFullScreenIntent(PendingIntent.getActivity(app, 1, Intent(page).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE), true)
        val caller = Person.Builder().setName(who).build()
        val answer = if (answersOnItsPage) PendingIntent.getActivity(app, 2, Intent(page).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE) else button(Button.ANSWER)
        if (styled) setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, button(Button.DECLINE), answer))
        else setContentTitle(who).setContentText("Chamada de voz").addAction(0, "Recusar", button(Button.DECLINE)).addAction(0, "Atender", answer)
    }

    private fun ongoing(who: String) = build {
        if (styled) setStyle(NotificationCompat.CallStyle.forOngoingCall(Person.Builder().setName(who).build(), button(Button.DECLINE)))
        else setContentTitle(who).setContentText("Em chamada")
    }

    private fun button(button: Button) = PendingIntent.getBroadcast(app, 3 + button.ordinal, Intent(action(button)).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)

    @Suppress("DEPRECATION") // the only public constructor
    private fun build(how: NotificationCompat.Builder.() -> Unit): StatusBarNotification {
        val n = NotificationCompat.Builder(app, "calls").setSmallIcon(R.mipmap.ic_launcher).apply {
            if (!plain) setCategory(NotificationCompat.CATEGORY_CALL).setOngoing(true).setGroup("call_notification_group").setGroupSummary(true)
        }.apply(how).build()
        return StatusBarNotification(pkg, pkg, 23, null, 1000, 0, 0, n, Process.myUserHandle(), System.currentTimeMillis() - age)
    }

    /** Puts it in the shade, in the place of what it had there. */
    fun post(sbn: StatusBarNotification) {
        notice = sbn
        tells(sbn, true)
    }

    /** Takes its notice away. */
    fun take() {
        val gone = notice ?: return
        notice = null
        tells(gone, false)
    }
}
