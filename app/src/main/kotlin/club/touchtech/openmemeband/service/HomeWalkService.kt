package club.touchtech.openmemeband.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.service.WalkNotification.Shown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps a walk of six minutes going with the phone in a pocket and its screen off. Android tells where the phone is, and lets its voice be heard, only while an
 * app is seen or has a service like this one, begun while it was. It stays until the last word of the walk is said, and leaves the result behind.
 */
class HomeWalkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notices by lazy { WalkNotification(this) }
    private val swipe by lazy {
        PendingIntent.getService(this, ID, Intent(this, HomeWalkService::class.java).setAction(SWIPED), PendingIntent.FLAG_IMMUTABLE)
    }
    private var following: Job? = null

    /** The user swiped the notification away, and it doesn't come back before the result. */
    private var swiped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == SWIPED) {
            swiped = true
            _current.value = null
            return START_NOT_STICKY
        }
        following?.cancel()
        swiped = false
        val walk = walk
        val shown = notices.shown(walk?.value)
        if (walk != null && shown != null && enterForeground(shown)) {
            following = scope.launch {
                follow(walk, shown)
                stopSelf()
            }
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        _current.value = null
        super.onDestroy()
    }

    private fun enterForeground(shown: Shown): Boolean = try {
        val notice = notices.build(shown, swipe)
        ServiceCompat.startForeground(this, ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        _current.value = notice
        true
    } catch (e: Exception) {
        // No longer allowed to know where the phone is, or the app was left in this very moment. With the screen on the walk goes on all the same.
        LogBook.w("Home walk: no service", e)
        false
    }

    private suspend fun follow(walk: StateFlow<HomeWalk.State?>, first: Shown) {
        var posted: Shown? = first
        var postedAt = SystemClock.elapsedRealtime()
        val power = getSystemService(PowerManager::class.java)
        walk.map(notices::shown).distinctUntilChanged()
            .transformWhile {
                emit(it)
                it != null && it.end == null
            }
            .collectLatest { shown ->
                if (shown == null || shown == posted) return@collectLatest
                if (shown.onlyNumbersMoved(posted)) {
                    val every = if (power?.isInteractive != false) UPDATE_EVERY_MS else UPDATE_DARK_MS
                    delay(postedAt + every - SystemClock.elapsedRealtime())
                }
                post(shown)
                posted = shown
                postedAt = SystemClock.elapsedRealtime()
            }
        _current.value = null
        // The last word is only just being said.
        withTimeoutOrNull(LAST_WORD_MS) { walk.first { it?.stage != Stage.OVER } }
        val result = notices.shown(walk.value)?.takeIf { it.end != null }
        ServiceCompat.stopForeground(this, if (result == null) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH)
        // Until now it was the service's, which can't be swiped away for good.
        if (result != null) post(result)
    }

    private fun post(shown: Shown) {
        if (swiped && shown.end == null) return
        val notice = notices.build(shown, swipe)
        _current.value = notice.takeIf { shown.end == null }
        getSystemService(NotificationManager::class.java)?.notify(ID, notice)
    }

    internal companion object {
        const val ID = 41430
        private const val SWIPED = "club.touchtech.openmemeband.WALK_SWIPED"
        private const val UPDATE_EVERY_MS = 2_000L
        private const val UPDATE_DARK_MS = 5_000L

        /** As long as the longest sentence about a result takes, with the voice's own delay. */
        private const val LAST_WORD_MS = 8_000L

        /** The walk that the service is there for: it goes on in this process only. */
        @Volatile private var walk: StateFlow<HomeWalk.State?>? = null
        private val _current = MutableStateFlow<Notification?>(null)

        /** The notification of a walk under way, for [BandService] to use as its own: the app has one lasting notification at a time. */
        val current: StateFlow<Notification?> = _current.asStateFlow()

        /** To be called while the app is seen. */
        fun start(context: Context, walk: StateFlow<HomeWalk.State?>) {
            this.walk = walk
            try {
                context.startService(Intent(context, HomeWalkService::class.java))
            } catch (e: IllegalStateException) {
                // The app was left in this very moment.
                LogBook.w("Home walk: no service", e)
            }
        }

        /** The result was seen in the app. */
        fun clear(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.cancel(ID)
        }
    }
}
