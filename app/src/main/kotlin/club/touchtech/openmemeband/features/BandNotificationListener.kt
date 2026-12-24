package club.touchtech.openmemeband.features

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
        features.onShade { runCatching { activeNotifications }.getOrNull()?.toList() }
    }

    override fun onListenerDisconnected() {
        if (active === this) active = null
        LogBook.i("Notification access disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        runCatching { features.phoneAlarm.onPosted(sbn) }.onFailure { LogBook.w("The phone's alarm went unseen", it) }
        val navigation = runCatching { features.navigation.onPosted(sbn) }.onFailure { LogBook.w("Navigation update failed", it) }.getOrDefault(false)
        if (navigation) return
        runCatching { features.notifications.onPosted(sbn) }.onFailure { LogBook.w("Forwarding failed", it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        runCatching { features.phoneAlarm.onRemoved(sbn) }.onFailure { LogBook.w("The end of the phone's alarm went unseen", it) }
        runCatching { features.navigation.onRemoved(sbn) }.onFailure { LogBook.w("Navigation end failed", it) }
        runCatching { features.notifications.onRemoved(sbn) }.onFailure { LogBook.w("Dismiss sync failed", it) }
    }

    companion object {
        @Volatile
        var active: BandNotificationListener? = null
            private set
    }
}
