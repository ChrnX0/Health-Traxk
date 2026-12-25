package club.touchtech.openmemeband.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.says

/** The phone's notification that no copy goes to Drive any more, once each time that they stop. */
internal object DriveBackupNotice {
    private const val CHANNEL = "drive_backup"
    private const val ID = 41400

    /** Tells [why] they stopped. With null they go again, and it is taken back. */
    fun tell(context: Context, why: DriveBackup.Issue?) {
        val shown = NotificationManagerCompat.from(context)
        if (why == null) {
            shown.cancel(ID)
            return
        }
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        // Without a sound: it can wait until the phone is looked at.
        system.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.traxk_drive_title), NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.traxk_drive_stopped))
            .says(context.getString(why.text))
            .setContentIntent(RouteRequest.onTap(context, ID, RouteRequest.DRIVE_BACKUP))
            .setAutoCancel(true)
            .build()
        try {
            shown.notify(ID, notification)
        } catch (_: SecurityException) {
            // Notifications aren't allowed. The page of the data and Controle tell it too.
        }
    }
}
