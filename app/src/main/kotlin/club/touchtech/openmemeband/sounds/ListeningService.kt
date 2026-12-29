package club.touchtech.openmemeband.sounds

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ListeningEnd

/** The proof that a night was heard on this phone, an hour of it at least: until then its pages are in testing. */
internal const val NIGHT_HEARD = "night_heard"

private const val ENOUGH_MINUTES = 60

/**
 * Keeps the app listening while the screen is off. Android lends the microphone only to a service that began with the app in view, or by the button of one
 * of its notifications, and shows a notification and a green dot for as long as it runs. [NightListening] does the listening, and says when it is over.
 */
class ListeningService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sounds = features.nightSounds
        if (intent?.action == STOP) sounds.stop(ListeningEnd.ASKED) else if (enterForeground()) sounds.start { night -> mainExecutor.execute { over(night) } }
        if (sounds.now.value == null) leave()
        // Android starts no microphone by itself, so begun again it would only fail.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        features.nightSounds.stop(ListeningEnd.CUT)
        super.onDestroy()
    }

    private fun over(night: HeardNight) {
        leave()
        if (night.minutes.size >= ENOUGH_MINUTES) features.settingMemory.provedApart(NIGHT_HEARD)
        if (night.why != ListeningEnd.ASKED) ListeningNotices.over(this, night)
    }

    private fun leave() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * False without the permission for the microphone, which may have been taken away since the button that was tapped was shown. Android closes an app
     * whose service promised a notification and gives none, so then it is shown for the moment that it takes to leave.
     */
    private fun enterForeground(): Boolean {
        val notice = ListeningNotices.listening(this, features.nightSounds.now.value?.start ?: (System.currentTimeMillis() / 1000))
        try {
            startForeground(ListeningNotices.LISTENING, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            ListeningNotices.begun(this)
            return true
        } catch (e: Exception) {
            LogBook.w("Night sounds: Android refuses the service", e)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { startForeground(ListeningNotices.LISTENING, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) }
        }
        ListeningNotices.refused(this)
        return false
    }

    companion object {
        private const val STOP = "club.touchtech.openmemeband.STOP_LISTENING"

        fun starting(context: Context): Intent = Intent(context, ListeningService::class.java)

        fun stopping(context: Context): Intent = starting(context).setAction(STOP)

        /** Begins to listen, with the app in view. */
        fun start(context: Context) = ask(context, starting(context))

        fun stop(context: Context) = ask(context, stopping(context))

        // With the app in view a plain start is always allowed, and it carries no deadline. See BandService.
        private fun ask(context: Context, intent: Intent) {
            runCatching { context.startService(intent) }.onFailure { LogBook.w("Night sounds: the service wasn't reached", it) }
        }
    }
}
