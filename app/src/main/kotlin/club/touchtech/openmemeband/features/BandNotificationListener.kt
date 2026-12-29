package club.touchtech.openmemeband.features

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features

/**
 * The system binds this once the user grants notification access. It feeds the forwarder and
 * also lets the music feature see media sessions.
 */
class BandNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        active = this
        LogBook.i("Notification access connected")
        features.music.onListenerConnected()
        // Asked only once the settings are read. Android may have let go of this listener by then, and what it last saw is no longer what is there.
        features.onShade { if (active === this) runCatching { activeNotifications }.getOrNull()?.toList() else null }
    }

    override fun onListenerDisconnected() {
        if (active === this) active = null
        LogBook.i("Notification access disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        runCatching { features.moments.onPosted(sbn) }.onFailure { LogBook.w("Not looked at for the pulse", it) }
        runCatching { features.phoneAlarm.onPosted(sbn) }.onFailure { LogBook.w("The phone's alarm went unseen", it) }
        val call = runCatching { features.calls.onPosted(sbn) }.onFailure { LogBook.w("An app's call went unseen", it) }.getOrDefault(false)
        if (call) return
        val navigation = runCatching { features.navigation.onPosted(sbn) }.onFailure { LogBook.w("Navigation update failed", it) }.getOrDefault(false)
        if (navigation) return
        runCatching { features.notifications.onPosted(sbn) }.onFailure { LogBook.w("Forwarding failed", it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        runCatching { features.moments.onRemoved(sbn) }.onFailure { LogBook.w("Not looked at for the pulse", it) }
        runCatching { features.phoneAlarm.onRemoved(sbn) }.onFailure { LogBook.w("The end of the phone's alarm went unseen", it) }
        runCatching { features.calls.onRemoved(sbn) }.onFailure { LogBook.w("The end of an app's call went unseen", it) }
        runCatching { features.navigation.onRemoved(sbn) }.onFailure { LogBook.w("Navigation end failed", it) }
        runCatching { features.notifications.onRemoved(sbn) }.onFailure { LogBook.w("Dismiss sync failed", it) }
    }

    /** Whether the phone calls the person's attention to it: a chat put in silence, or one that comes in "do not disturb", is only there to be found. */
    internal fun alerts(sbn: StatusBarNotification): Boolean {
        val rank = Ranking()
        if (currentRanking?.getRanking(sbn.key, rank) != true) return true
        return rank.importance >= NotificationManager.IMPORTANCE_DEFAULT && rank.matchesInterruptionFilter()
    }

    companion object {
        @Volatile
        var active: BandNotificationListener? = null
            private set

        /**
         * Has Android begin anew to give the app the notifications. Only then does it look at whether the app has a band registered,
         * without which it hides, since Android 15, the texts with verification codes.
         */
        fun bindAgain(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
            val listener = active ?: return // Android binds it by itself, and looks then
            LogBook.i("Asking for the notification access to begin anew")
            // One alone isn't enough: Android binds again only what was let go.
            runCatching { listener.requestUnbind() }.onFailure { LogBook.w("Couldn't let go of the notifications", it) }
            runCatching { requestRebind(ComponentName(context, BandNotificationListener::class.java)) }.onFailure { LogBook.w("Couldn't ask for the notifications again", it) }
        }
    }
}
