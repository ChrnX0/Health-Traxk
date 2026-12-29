package club.touchtech.openmemeband.features

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import androidx.core.app.NotificationCompat
import androidx.core.os.BundleCompat

/**
 * A call that rings in another app, such as WhatsApp. Android tells nothing of those but the notice that the app puts up, and in it the
 * buttons that take the call or turn it down.
 */
internal class AppCall(
    /** The app's name. */
    val app: String,
    val name: String?,
    private val answer: PendingIntent?,
    private val decline: PendingIntent?,
) {
    fun canAnswer(opens: () -> Boolean) = works(answer, opens)

    /** Whether it can be turned down from the wrist, and was asked to be. */
    fun decline(context: Context, opens: () -> Boolean) = works(decline, opens) && runCatching { decline!!.touch(context) }.isSuccess

    fun answer(context: Context, opens: () -> Boolean) = works(answer, opens) && runCatching { answer!!.touch(context) }.isSuccess

    /** One that opens a page needs a band registered with Android: [opens]. */
    private fun works(button: PendingIntent?, opens: () -> Boolean) = button != null && (!button.opensPage || opens())

    companion object {
        /** On Samsung phones the call screen is an app of its own. */
        private const val SAMSUNG_CALLS = "com.samsung.android.incallui"

        /** The apps that show the phone's own calls. */
        fun phoneApps(context: Context): Set<String> {
            val telecom = context.getSystemService(TelecomManager::class.java)
            return setOfNotNull(telecom.defaultDialerPackage, telecom.systemDialerPackage, SAMSUNG_CALLS)
        }

        /** The notice says that a call comes in, and not that one is on the line or was missed. */
        fun rings(notice: Notification): Boolean {
            val type = notice.extras.getInt(NotificationCompat.EXTRA_CALL_TYPE)
            if (type != 0) return type == NotificationCompat.CallStyle.CALL_TYPE_INCOMING
            // Without the style of a call, only one that comes in asks for the whole screen.
            return notice.category == Notification.CATEGORY_CALL && notice.fullScreenIntent != null
        }

        /** The notice says that somebody is on the line. */
        fun goesOn(notice: Notification): Boolean {
            val type = notice.extras.getInt(NotificationCompat.EXTRA_CALL_TYPE)
            if (type != 0) return type == NotificationCompat.CallStyle.CALL_TYPE_ONGOING
            return notice.category == Notification.CATEGORY_CALL && notice.fullScreenIntent == null && notice.flags and Notification.FLAG_ONGOING_EVENT != 0
        }

        /** Who is at the other end. In the style of a call Android itself writes it there. */
        private fun nameOn(notice: Notification): String? = notice.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }

        /** Who is on the line, for sure: without the style of a call the title may as well say that there is one. */
        fun withWhom(notice: Notification): String? = nameOn(notice).takeIf { notice.extras.getInt(NotificationCompat.EXTRA_CALL_TYPE) != 0 }

        fun declineOf(notice: Notification): PendingIntent? = button(notice, NotificationCompat.EXTRA_DECLINE_INTENT)

        /** The call that [sbn] says is ringing. The phone's own comes another way, with its number. */
        fun of(context: Context, sbn: StatusBarNotification): AppCall? {
            val notice = sbn.notification
            if (!rings(notice) || sbn.packageName == context.packageName || sbn.packageName in phoneApps(context)) return null
            return AppCall(
                app = context.appLabel(sbn.packageName),
                name = nameOn(notice),
                answer = button(notice, NotificationCompat.EXTRA_ANSWER_INTENT),
                decline = declineOf(notice),
            )
        }

        private fun button(notice: Notification, key: String) = BundleCompat.getParcelable(notice.extras, key, PendingIntent::class.java)
    }
}
