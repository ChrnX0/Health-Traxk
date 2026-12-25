package club.touchtech.openmemeband.data

import android.app.Notification
import android.app.Person
import android.content.Context
import android.service.notification.StatusBarNotification

/**
 * What Android gives to an app that reads the notifications in the place of one whose text it keeps from it. Made step by step as
 * Android 15 and 17 make them in NotificationManagerService (createBaseRedactedNotification, redactSbnForOtp, redactSbnForAppLock),
 * which no test runs. The hour, the key and the flags stay those of the original, and nothing says that it is a copy.
 */
object HiddenNotices {
    /** What Android 17 was seen to write for a message with a verification code, in the language of the phone. */
    const val CODE = "Sensitive notification content hidden"
    const val CODE_IN_PORTUGUESE = "Conteúdo de notificação sensível oculto"

    /** Since Android 15: of a message with a verification code, for an app that has no watch or band registered with Android. */
    fun withCode(context: Context, sbn: StatusBarNotification, says: String = CODE): StatusBarNotification = copy(context, sbn, says) { template ->
        when (template) {
            MESSAGES -> setStyle(oneMessage(says, NOBODY))
            Notification.BigTextStyle::class.java.name -> setStyle(Notification.BigTextStyle().bigText(says).setBigContentTitle("").setSummaryText(""))
        }
    }.apply {
        val extras = notification.extras
        if (extras.containsKey(Notification.EXTRA_TITLE_BIG)) extras.putString(Notification.EXTRA_TITLE_BIG, extras.getString(Notification.EXTRA_TITLE))
        listOf(Notification.EXTRA_SUB_TEXT, Notification.EXTRA_TEXT_LINES, Notification.EXTRA_LARGE_ICON_BIG).forEach(extras::remove)
    }

    /** Since Android 17: of everything that comes from an app that the person locked, for every app, also one with a band registered. */
    fun ofLockedApp(context: Context, sbn: StatusBarNotification, inBubble: Boolean = false): StatusBarNotification {
        val says = if (sbn.notification.extras.getString(Notification.EXTRA_TEMPLATE) == MESSAGES) "New message" else "New notification"
        return copy(context, sbn, says) { template ->
            // Android looks for who wrote last, but in the copy, where the list of messages is no longer.
            val writer = { (style as Notification.MessagingStyle).messages.lastOrNull { !it.senderPerson?.name.isNullOrEmpty() }?.senderPerson ?: NOBODY }
            setStyle(if (template == MESSAGES && inBubble) oneMessage(says, writer()) else null)
        }
    }

    private val MESSAGES = Notification.MessagingStyle::class.java.name
    private val NOBODY get() = Person.Builder().setName("").build()

    private fun oneMessage(says: String, from: Person) =
        Notification.MessagingStyle(from).addMessage(Notification.MessagingStyle.Message(says, System.currentTimeMillis(), from))

    private fun copy(context: Context, sbn: StatusBarNotification, says: String, change: Notification.Builder.(template: String?) -> Unit): StatusBarNotification {
        val pm = context.packageManager
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)) }.getOrDefault(sbn.packageName)
        val n = Notification.Builder.recoverBuilder(context, light(sbn.notification))
            .setContentTitle(label).setContentText(says).setSubText(null).setActions()
            .apply { change(sbn.notification.extras.getString(Notification.EXTRA_TEMPLATE)) }
            .build()
        @Suppress("DEPRECATION") // the only public constructor
        return StatusBarNotification(sbn.packageName, sbn.opPkg, sbn.id, sbn.tag, sbn.uid, 0, 0, n, sbn.user, sbn.postTime)
    }

    /** Android begins with its own light copy, which leaves people, pictures and lists behind, but not every text. */
    private fun light(n: Notification) = Notification().also {
        Notification::class.java.getMethod("cloneInto", Notification::class.java, Boolean::class.javaPrimitiveType).invoke(n, it, false)
    }
}
