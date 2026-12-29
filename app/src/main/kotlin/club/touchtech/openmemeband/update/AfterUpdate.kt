package club.touchtech.openmemeband.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.updater
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** An update closes the app in the hands of whoever asked for it. The new version opens it again, or says where it is when Android doesn't let it. */
internal object AfterUpdate {
    private const val CHANNEL = "updated"
    private const val ID = 41410

    /** Android leaves out an app that may not open by itself, and says nothing of it. */
    private const val OPENS_IN_MS = 1_500L

    private var told = false

    suspend fun bringBack(context: Context) = withContext(Dispatchers.Main.immediate) {
        if (!context.updater.wasSeenClosing()) return@withContext
        runCatching { context.startActivity(RouteRequest.intent(context)) }
        delay(OPENS_IN_MS)
        if (!context.updater.inFront) tell(context)
    }

    private fun tell(context: Context) {
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        // It shows over whatever is on the screen, where the app was a moment ago, and makes no sound: nobody has to be called.
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.upd_section), NotificationManager.IMPORTANCE_HIGH)
        channel.setSound(null, null)
        system.createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.upd_done))
            .says(context.getString(R.string.upd_done_open))
            .setContentIntent(RouteRequest.onTap(context, ID))
            .setAutoCancel(true)
            // Whoever went on with something else has no use for it.
            .setTimeoutAfter(TimeUnit.MINUTES.toMillis(5))
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID, notification)
            told = true
        } catch (_: SecurityException) {
            // Notifications aren't allowed. The app is where it always is.
        }
    }

    /** The app is open. */
    fun takeBack(context: Context) {
        if (told) NotificationManagerCompat.from(context).cancel(ID)
        told = false
    }
}
