package club.touchtech.openmemeband

import android.app.Notification
import androidx.core.app.NotificationCompat

/**
 * What a notification says under its title. Android shows one line of it, and no more than that once the notification is opened, unless it is
 * told that there may be more to read. [whole] is for a notification that says more when it is opened.
 */
internal fun NotificationCompat.Builder.says(text: CharSequence, whole: CharSequence = text): NotificationCompat.Builder =
    setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(whole))

/** The same for a notification made without the support library. */
internal fun Notification.Builder.says(text: CharSequence, whole: CharSequence = text): Notification.Builder =
    setContentText(text).setStyle(Notification.BigTextStyle().bigText(whole))
