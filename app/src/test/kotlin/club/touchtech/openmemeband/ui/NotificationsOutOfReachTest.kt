package club.touchtech.openmemeband.ui

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's notifications on the wrist, while the two are apart and once they meet again. */
class NotificationsOutOfReachTest : RealUse() {
    @Suppress("DEPRECATION") // the only public constructor
    private fun posted() = StatusBarNotification(
        CHAT, CHAT, 1, null, 1000, 0, 0, Notification.Builder(app, "c").setContentTitle("Ana").setContentText("Oi").build(), Process.myUserHandle(), System.currentTimeMillis(),
    )

    private fun heard(command: String) = band.commands.count { it == command }

    private fun arrive() {
        use()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        await { app.features.state.value.notificationsOn }
        app.features.notifications.onPosted(posted())
        assertTrue("never reached the band", await { heard("7/0") == 1 })
    }

    private fun meetAgain() {
        assertEquals("nobody there to hear it", 0, heard("7/1"))
        band.turnOn()
        connected()
        assertTrue("still on the wrist: ${band.commands}", await { heard("7/1") == 1 })
    }

    @Test
    fun `a message read on the phone in another room leaves the wrist too`() {
        arrive()
        band.carryAway()
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        app.features.notifications.onRemoved(posted())
        settle(600)
        meetAgain()
    }

    @Test
    fun `and so it does when the phone hadn't noticed yet that the band was gone`() {
        arrive()
        band.carryAway(noticedAfterMs = 3_000)
        app.features.notifications.onRemoved(posted())
        assertTrue("noticed too soon for this test", app.bandManager.link.value is LinkState.Connected)
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        meetAgain()
    }

    private companion object {
        const val CHAT = "chat.app"
    }
}
