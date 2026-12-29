package club.touchtech.openmemeband.features

import android.app.Notification
import androidx.core.app.NotificationCompat

/** The newest message of the chat that a notification shows, in the style that Android has for chats. Apps of mail don't use it. */
internal class ChatMessage private constructor(
    /** Who wrote it, as that app calls them. */
    val sender: String?,
    /** What the chat is called, when the app says so. */
    val chat: String?,
    /** The same when it is a chat of several people. */
    val group: String?,
    val text: String,
    /** The user's own, a reply: no news. */
    val fromMe: Boolean,
    /** From nobody to nobody, and the only one: that is how Android hides a message. */
    val anonymous: Boolean,
    /** When each message of the chat was written, the newest one last. */
    val times: List<Long>,
) {
    companion object {
        /** Null for what shows no chat. */
        fun of(notice: Notification): ChatMessage? {
            val messaging = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notice) ?: return null
            val last = messaging.messages.lastOrNull() ?: return null
            val me = messaging.user.name?.toString()
            val sender = last.person?.name?.toString()
            val chat = messaging.conversationTitle?.toString()
            return ChatMessage(
                sender = sender,
                chat = chat,
                // Some apps name the chat without flagging it as a group, so a name that isn't the sender counts too.
                group = chat.takeIf { sender != null && (messaging.isGroupConversation || chat != sender) },
                text = last.text?.toString().orEmpty(),
                // A message with no sender, or sent as the user, is the user's own.
                fromMe = last.person == null || (me != null && sender == me && last.person?.key == messaging.user.key),
                anonymous = me == "" && sender == "" && messaging.messages.size == 1,
                times = messaging.messages.map { it.timestamp },
            )
        }

        /**
         * Whether the newest of these [times] is of a new message although it may say the same as the one written at [before], which has to be still in
         * the chat: some apps give all of them another time whenever they post the chat again.
         */
        fun isNews(times: List<Long>, before: Long?): Boolean = before != null && times.isNotEmpty() && times.last() > before && before in times.dropLast(1)
    }
}
