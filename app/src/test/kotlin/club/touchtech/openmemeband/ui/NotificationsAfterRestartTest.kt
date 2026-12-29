package club.touchtech.openmemeband.ui

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The phone's notifications on the wrist after Android closed the app, as it also does to install an update. The wrist goes on
 * showing what it had and the phone goes on without the app, so the app has to find out by itself where the two stand.
 */
class NotificationsAfterRestartTest : ShadeInUse() {
    private fun comes(id: Int = 1, text: String = "mensagem $id") {
        val open = PendingIntent.getActivity(app, id, Intent(OPEN).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
        comes(Notification.Builder(app, "c").setContentTitle("Ana").setContentText(text).setContentIntent(open).build(), CHAT, id)
    }

    private fun isRead(id: Int = 1) = goes(id)

    private fun start() {
        use()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        await { app.features.state.value.notificationsOn }
        listen()
    }

    private val wrist get() = band.notices.values.map { it.body }.sorted()

    private fun wristShows(vararg texts: String) {
        val fine = await { wrist == texts.toList() }
        assertTrue("the wrist has $wrist, sent ${band.commands}", fine)
    }

    private fun buzzes() = band.commands.count { it == "7/0" }

    @Test
    fun `what is read afterwards leaves the wrist`() {
        start()
        comes(1)
        comes(2)
        wristShows("mensagem 1", "mensagem 2")
        restart()
        isRead(1)
        wristShows("mensagem 2")
    }

    @Test
    fun `what was read while the app was closed leaves the wrist`() {
        start()
        comes(1)
        comes(2)
        wristShows("mensagem 1", "mensagem 2")
        restart { isRead(1) }
        wristShows("mensagem 2")
        assertEquals("the other one buzzed again", 2, buzzes())
    }

    @Test
    fun `what comes while the app is closed reaches the wrist once it is back`() {
        start()
        comes(1)
        wristShows("mensagem 1")
        restart { comes(2) }
        wristShows("mensagem 1", "mensagem 2")
        assertEquals(2, buzzes())
    }

    /** The band tells them apart by a number the app gives each one, and a new app must not start over. */
    @Test
    fun `what comes after a restart leaves the others on the wrist`() {
        start()
        comes(1)
        comes(2)
        comes(3)
        wristShows("mensagem 1", "mensagem 2", "mensagem 3")
        restart()
        comes(4)
        val fine = await { wrist == listOf("mensagem 1", "mensagem 2", "mensagem 3", "mensagem 4") }
        assertTrue("$wrist", fine)
    }

    /** Both waits in one: out of reach when it came, and the app closed before the band was back. */
    @Test
    fun `what waited for the band still goes to it`() {
        start()
        band.carryAway()
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        comes(1)
        settle(600)
        letGo()
        closedByAndroid()
        listen()
        open()
        band.turnOn()
        connected()
        wristShows("mensagem 1")
    }

    /** Android may stop telling the app for a while without closing it. */
    @Test
    fun `what comes while the app is told nothing reaches the wrist too`() {
        start()
        comes(1)
        wristShows("mensagem 1")
        letGo()
        comes(2)
        listen()
        comes(3)
        wristShows("mensagem 1", "mensagem 2", "mensagem 3")
    }

    /** The app reads its settings before it looks, and on a busy phone that takes a while: by then Android may have let go of that listener. */
    @Test
    fun `a listener that was let go of has no say in what is on the phone`() {
        start()
        comes(1)
        wristShows("mensagem 1")
        onABusyPhone {
            listen()
            letGo()
            listen()
            comes(2)
        }
        wristShows("mensagem 1", "mensagem 2")
        settle(1_200)
        assertEquals("something left the wrist: ${band.commands}", 0, band.commands.count { it == "7/1" })
        wristShows("mensagem 1", "mensagem 2")
    }

    @Test
    fun `what was on the phone before the app could see it stays there`() {
        use()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        await { app.features.state.value.notificationsOn }
        comes(1)
        settle(600)
        listen()
        comes(2)
        wristShows("mensagem 2")
        settle(1_200)
        assertEquals(1, buzzes())
    }

    @Test
    fun `a chat that goes on takes the place of its older text`() {
        start()
        comes(1, "Oi")
        wristShows("Oi")
        restart()
        comes(1, "Oi, tudo bem?")
        wristShows("Oi, tudo bem?")
        comes(1, "Oi, tudo bem?")
        settle(600)
        assertEquals("the same text buzzed again", 2, buzzes())
    }

    @Test
    fun `cleared on the wrist, it leaves the phone`() {
        start()
        comes(1)
        wristShows("mensagem 1")
        restart()
        band.clear(band.notices.keys.single())
        assertTrue(await { listener!!.activeNotifications.isEmpty() })
    }

    /** The list of apps to pick from starts with the ones that say something on this phone. */
    @Test
    fun `the apps that wrote before are still known`() {
        start()
        comes(1)
        wristShows("mensagem 1")
        restart()
        assertTrue(await { app.features.notifications.recentApps.value == listOf(CHAT) })
    }

    @Test
    fun `it still opens on the phone`() {
        registered()
        start()
        comes(1)
        wristShows("mensagem 1")
        restart()
        while (shadowOf(app).nextStartedActivity != null) Unit
        band.openOnPhone(band.notices.keys.single())
        assertTrue(await { shadowOf(app).nextStartedActivity?.action == OPEN })
    }

    @Test
    fun `a daily question can still be answered on the wrist`() {
        start()
        val now = LocalTime.now()
        WristQuestionStore.save(app, WristQuestions.Question("q", "Tomou o remédio?", (now.hour * 60 + now.minute + 1) % 1440))
        later(2)
        WristClock.check(app)
        assertTrue("${band.commands}", await { band.notices.values.any { it.title == "Tomou o remédio?" } })
        restart()
        band.openOnPhone(band.notices.keys.single())
        assertTrue(await { WristQuestionStore.answers(app).isNotEmpty() })
        with(WristQuestionStore.answers(app).single()) { assertEquals("q" to true, question to yes) }
        assertEquals(LocalDate.now().toEpochDay(), WristQuestionStore.answers(app).single().day)
        wristShows()
    }

    private companion object {
        const val CHAT = "chat.app"
        const val OPEN = "chat.app.OPEN"
    }
}
