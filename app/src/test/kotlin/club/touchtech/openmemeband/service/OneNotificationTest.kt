package club.touchtech.openmemeband.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** The app has one lasting notification at a time: the workout's stands in for the connection's. */
@RunWith(RobolectricTestRunner::class)
// The same modes as RealApp, so both run in one sandbox: the made-up key store is registered once per process.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = OpenMemeBandApp::class, qualifiers = "pt-rBR")
class OneNotificationTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenMemeBandApp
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

    @Test
    fun `a workout takes the connection's place and gives it back`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val band = SimulatedBand(app)
        band.connect()
        runBlocking { app.bandManager.settings.setKeepConnected(true) }
        val controller = Robolectric.buildService(BandService::class.java).create()
        val service = controller.get()
        try {
            // The service first tries the phone's own Bluetooth, which isn't there; then the simulated band takes over.
            await("first attempt") { (app.bandManager.link.value as? LinkState.Waiting)?.lastError != null }
            band.connect()
            await("connected") { shade.getNotification(1)?.extras?.getCharSequence(Notification.EXTRA_TITLE) == "Pulseira conectada" }
            assertEquals("Bateria 72%", shade.getNotification(1).extras.getCharSequence(Notification.EXTRA_TEXT))
            assertNull(shade.getNotification(1).extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
            val gps = app.features.health.gps
            gps.onBand(Incoming.Workout(WorkoutMessage.Open(308, listOf(2), null)))
            await("the workout's") { shadowOf(service).lastForegroundNotificationId == WorkoutNotification.ID && shade.getNotification(1) == null }
            assertNotNull(shade.getNotification(WorkoutNotification.ID))
            gps.onBand(Incoming.Workout(WorkoutMessage.Status(null, 308, 3, emptyList())))
            await("the connection's again") { shadowOf(service).lastForegroundNotificationId == 1 && shade.getNotification(1) != null }
            await("only one") { shade.getNotification(WorkoutNotification.ID) == null }
        } finally {
            runBlocking { app.bandManager.settings.setKeepConnected(false) }
            await("the service ends") { app.bandManager.link.value is LinkState.Idle }
            controller.destroy()
            band.disconnect(LinkState.Idle)
        }
    }
}
