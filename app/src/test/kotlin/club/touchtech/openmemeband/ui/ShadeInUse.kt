package club.touchtech.openmemeband.ui

import android.app.Notification
import android.app.NotificationManager
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.ranking
import club.touchtech.openmemeband.data.rankingMap
import club.touchtech.openmemeband.features.BandNotificationListener
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** A phone in whose shade other apps write, and the part of this app that Android tells of it. */
abstract class ShadeInUse : RealUse() {
    /** What is in the shade, with or without this app. */
    protected val inShade = LinkedHashMap<String, StatusBarNotification>()

    /** Null while Android tells the app nothing. */
    protected var listener: BandNotificationListener? = null
        private set

    /** The app [from] writes [n], over what it had there under the same [id]. From IMPORTANCE_DEFAULT on the phone may sound for it. */
    @Suppress("DEPRECATION") // the only public constructor
    protected fun comes(n: Notification, from: String, id: Int = 1, importance: Int = NotificationManager.IMPORTANCE_DEFAULT) {
        val sbn = StatusBarNotification(from, from, id, null, 1000, 0, 0, n, Process.myUserHandle(), System.currentTimeMillis())
        inShade[sbn.key] = sbn
        listener?.let {
            it.cancelNotification(sbn.key) // the older text gives way
            shadowOf(it).addActiveNotification(sbn)
            it.onNotificationPosted(sbn, rankingMap(ranking(importance, sbn.key)))
        }
    }

    /** It was read on the phone, or its app took it back. */
    protected fun goes(id: Int = 1) {
        val sbn = inShade.values.first { it.id == id }
        inShade -= sbn.key
        listener?.let {
            it.cancelNotification(sbn.key)
            it.onNotificationRemoved(sbn)
        }
    }

    /** Whether this app had Android clear something: it leaves the shade, and Android tells the app so as of any other. */
    protected fun clears(): Boolean {
        val there = listener!!.activeNotifications.map { it.key }.toSet()
        val gone = inShade.values.filter { it.key !in there }
        for (sbn in gone) {
            inShade -= sbn.key
            listener!!.onNotificationRemoved(sbn)
        }
        return gone.isNotEmpty()
    }

    /** Android lets the app see the shade. What is in it already isn't told one by one. */
    protected fun listen() {
        listener = Robolectric.setupService(BandNotificationListener::class.java).also { l ->
            inShade.values.forEach { shadowOf(l).addActiveNotification(it) }
            l.onListenerConnected()
        }
    }

    /** Android tells it nothing more, for a moment or because the person took the access away. */
    protected fun letGo() {
        listener?.onListenerDisconnected()
        listener = null
    }

    /** Android starts the listener as soon as the app runs again, before its settings are read. */
    protected fun restart(meanwhile: () -> Unit = {}) {
        letGo()
        closedByAndroid()
        meanwhile()
        listen()
        open()
        connected()
    }

    /** Does [what] while the phone is so busy that nothing of the app goes on in the background. */
    protected fun onABusyPhone(what: () -> Unit) {
        val rest = CountDownLatch(1)
        repeat(Runtime.getRuntime().availableProcessors().coerceAtLeast(2)) { CoroutineScope(Dispatchers.Default).launch { rest.await() } }
        try {
            what()
        } finally {
            rest.countDown()
        }
    }

    @After
    fun stopListening() = letGo()
}
