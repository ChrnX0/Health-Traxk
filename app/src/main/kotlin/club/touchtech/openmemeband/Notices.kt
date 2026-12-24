package club.touchtech.openmemeband

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * What a notification says under its title. Android shows one line of it, and no more than that once the notification is opened, unless it is
 * told that there may be more to read. [whole] is for a notification that says more when it is opened.
 */
internal fun NotificationCompat.Builder.says(text: CharSequence, whole: CharSequence = text): NotificationCompat.Builder =
    setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(whole))

/** The same for a notification made without the support library. */
internal fun Notification.Builder.says(text: CharSequence, whole: CharSequence = text): Notification.Builder =
    setContentText(text).setStyle(Notification.BigTextStyle().bigText(whole))

/** Whether Android shows what is posted in [channel]: not while the user has it, or all notifications of the app, switched off. */
internal fun Context.showsNotices(channel: String): Boolean =
    NotificationManagerCompat.from(this).areNotificationsEnabled() &&
        getSystemService(NotificationManager::class.java)?.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
