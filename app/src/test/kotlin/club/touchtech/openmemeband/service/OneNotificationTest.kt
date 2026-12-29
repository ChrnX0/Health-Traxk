package club.touchtech.openmemeband.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import android.os.SystemClock
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.ui.RealApp
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The app has one lasting notification at a time: that of a workout or of a walk stands in for the connection's. */
@Config(qualifiers = "pt-rBR")
class OneNotificationTest : RealApp() {
    private val shade get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    /** The app's own scopes run on other threads, so this waits for them. */
    private fun await(what: String, done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            if (done()) return
            Thread.sleep(20)
        }
        throw AssertionError("$what: " + shade.allNotifications.map { it.extras.getCharSequence(Notification.EXTRA_TITLE) } + " link " + app.bandManager.link.value)
    }

    /** The service that keeps the band connected runs, with its own notification, and [then] something happens. */
    private fun connected(then: (BandService) -> Unit) {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val band = SimulatedBand(app)
        band.connect()
        runBlocking { app.bandManager.settings.setKeepConnected(true) }
        val controller = Robolectric.buildService(BandService::class.java).create()
        try {
            // The service first tries the phone's own Bluetooth, which isn't there; then the simulated band takes over.
            await("first attempt") { (app.bandManager.link.value as? LinkState.Waiting)?.lastError != null }
            band.connect()
            await("connected") { shade.getNotification(1)?.extras?.getCharSequence(Notification.EXTRA_TITLE) == "Pulseira conectada" }
            then(controller.get())
        } finally {
            runBlocking { app.bandManager.settings.setKeepConnected(false) }
            await("the service ends") { app.bandManager.link.value is LinkState.Idle }
            controller.destroy()
            band.disconnect(LinkState.Idle)
        }
    }

    @Test
    fun `a workout takes the connection's place and gives it back`() = connected { service ->
        assertEquals("Bateria 72%", shade.getNotification(1).extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(shade.getNotification(1).extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        val gps = app.features.health.gps
        gps.onBand(Incoming.Workout(WorkoutMessage.Open(308, listOf(2), null)))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        gps.onBand(Incoming.Workout(WorkoutMessage.Status(null, 308, 0, emptyList())))
        await("the workout's") { shadowOf(service).lastForegroundNotificationId == WorkoutNotification.ID && shade.getNotification(1) == null }
        assertNotNull(shade.getNotification(WorkoutNotification.ID))
        gps.onBand(Incoming.Workout(WorkoutMessage.Status(null, 308, 3, emptyList())))
        await("the connection's again") { shadowOf(service).lastForegroundNotificationId == 1 && shade.getNotification(1) != null }
        await("only one") { shade.getNotification(WorkoutNotification.ID) == null }
    }

    @Test
    fun `a walk of six minutes does the same, and its result stays`() = connected { service ->
        val walk = MutableStateFlow<HomeWalk.State?>(HomeWalk.State(null, Stage.WALKING, until = SystemClock.elapsedRealtime() + 300_000, metres = 80, pulse = 105))
        HomeWalkService.start(app, walk)
        val walking = Robolectric.buildService(HomeWalkService::class.java).create().startCommand(0, 1)
        try {
            await("the walk's") { shadowOf(service).lastForegroundNotificationId == HomeWalkService.ID && shade.getNotification(1) == null }
            // What the band tells meanwhile brings the connection's not back.
            app.bandManager.nudge()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
            assertNull(shade.getNotification(1))
            walk.value = HomeWalk.State(null, Stage.OVER, metres = 586, end = HomeWalk.End.Kept(1_800_000_000))
            await("the connection's again") { shadowOf(service).lastForegroundNotificationId == 1 && shade.getNotification(1) != null }
            await("the walk's service ends") { shadowOf(walking.get()).isStoppedBySelf }
            assertEquals("Você andou 586\u00a0metros", shade.getNotification(HomeWalkService.ID)?.extras?.getCharSequence(Notification.EXTRA_TITLE))
        } finally {
            walking.destroy()
        }
    }
}
