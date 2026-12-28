package club.touchtech.openmemeband.ui

import android.app.Notification
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock

/** The phone's notifications on the wrist, while the two are apart and once they meet again. */
class NotificationsOutOfReachTest : RealUse() {
    @Suppress("DEPRECATION") // the only public constructor
    private fun posted(id: Int = 1, text: String = "Oi") = StatusBarNotification(
        CHAT, CHAT, id, null, 1000, 0, 0, Notification.Builder(app, "c").setContentTitle("Ana").setContentText(text).build(), Process.myUserHandle(), System.currentTimeMillis(),
    )

    private fun heard(command: String) = band.commands.count { it == command }

    private fun together() {
        use()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        await { app.features.state.value.notificationsOn }
    }

    private fun arrive() {
        together()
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

    @Test
    fun `a message that comes with the band in another room is on the wrist when they meet`() {
        together()
        band.carryAway()
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        app.features.notifications.onPosted(posted())
        settle(600)
        assertEquals("nobody there to hear it", 0, heard("7/0"))
        band.turnOn()
        connected()
        assertTrue("never reached the wrist: ${band.commands}", await { heard("7/0") == 1 })
    }

    /** Until the phone notices that the band is gone it takes every message for delivered. */
    @Test
    fun `and so is one that came before the phone noticed`() {
        together()
        band.carryAway(noticedAfterMs = 3_000)
        app.features.notifications.onPosted(posted())
        assertTrue("noticed too soon for this test", app.bandManager.link.value is LinkState.Connected)
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        assertEquals("nobody there to hear it", 0, heard("7/0"))
        band.turnOn()
        connected()
        assertTrue("never reached the wrist: ${band.commands}", await { heard("7/0") == 1 })
    }

    @Test
    fun `what was read meanwhile doesn't buzz any more`() {
        arrive()
        band.carryAway()
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        app.features.notifications.onPosted(posted(2))
        app.features.notifications.onPosted(posted(3))
        app.features.notifications.onRemoved(posted(2))
        band.turnOn()
        connected()
        assertTrue("never reached the wrist: ${band.commands}", await { heard("7/0") == 2 })
        settle(1_500)
        assertEquals("the first arrived long ago and the second was read", 2, heard("7/0"))
    }

    /** How many times the phone has looked for the band until now. */
    private fun tries() = app.bandManager.history.attempts.value.size

    /** The phone lies on a table with its screen off: nothing else tells the app that its owner may be back. */
    @Test
    fun `a message has the phone look for a band that was away for long`() {
        together()
        leaveBehind()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
        band.turnOn()
        connectedSoonAfter { app.features.notifications.onPosted(posted()) }
        assertTrue("never reached the wrist: ${band.commands}", await { heard("7/0") == 1 })
    }

    /** Each time takes the phone five seconds of radio, and the band may be in a drawer for the day. */
    @Test
    fun `a chat that goes on and on has it look once a minute`() {
        together()
        leaveBehind()
        val before = tries()
        repeat(5) { app.features.notifications.onPosted(posted(id = it)) }
        aMoment()
        assertEquals("it had just looked", before, tries())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(45))
        aMoment()
        assertEquals("a minute after the last time", before + 1, tries())
        repeat(5) { app.features.notifications.onPosted(posted(id = it + 5)) }
        aMoment()
        assertEquals("it had just looked again", before + 1, tries())
    }

    /** The app looks at the clock every five seconds of its own. Fifteen go by on that clock meanwhile. */
    private fun aMoment() = pass(Duration.ofSeconds(5))

    /** Otherwise a chat in the first minutes would have it look every five minutes at once, for a band that is about to come back. */
    @Test
    fun `and the times it looks by itself stay where they were`() {
        together()
        leaveBehind()
        fun left() = nextTry!! - System.currentTimeMillis()
        val (left, at) = left() to SystemClock.elapsedRealtime()
        val before = tries()
        app.features.notifications.onPosted(posted())
        assertTrue("it never looked", await { tries() == before + 1 && nextTry != null })
        assertEquals(left - (SystemClock.elapsedRealtime() - at).toDouble(), left().toDouble(), 5_000.0)
    }

    private companion object {
        const val CHAT = "chat.app"
    }
}
