package club.touchtech.openmemeband.ui

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.ui.today.formatMinutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * What our own apps on the band show while the phone is used as it is: the phone's turn and the phone's night, also after the
 * two lost each other for a while.
 */
class BandAppsInUseTest : RealUse() {
    private var listener: BandNotificationListener? = null
    private var directions: StatusBarNotification? = null

    /** What Maps shows. It speaks when directions begin and at every step; standing still it can go long without a word. */
    @Suppress("DEPRECATION") // the only public constructor
    private fun maps(distance: String, road: String) {
        val n = Notification.Builder(app, "nav").setCategory(Notification.CATEGORY_NAVIGATION).setOngoing(true)
            .setContentTitle(distance).setContentText(road).setSubText("13 min · 4,6 km · 11:55").build()
        val sbn = StatusBarNotification(MAPS, MAPS, 1, null, 1000, 0, 0, n, Process.myUserHandle(), System.currentTimeMillis())
        listener?.let { l ->
            directions?.let { l.cancelNotification(it.key) } // the older step gives way
            shadowOf(l).addActiveNotification(sbn)
            l.onNotificationPosted(sbn)
        }
        directions = sbn
    }

    private fun arrived() {
        val sbn = checkNotNull(directions)
        directions = null
        listener?.let {
            it.cancelNotification(sbn.key)
            it.onNotificationRemoved(sbn)
        }
    }

    /** Android lets the app see the shade. What is in it already isn't told one by one. */
    private fun listen() {
        listener = Robolectric.setupService(BandNotificationListener::class.java).also { l ->
            directions?.let { shadowOf(l).addActiveNotification(it) }
            l.onListenerConnected()
        }
    }

    private fun start() {
        band.apps += SimulatedBand.QuickApp(MapsNavigation.NAV_APP, "Navegação")
        band.apps += SimulatedBand.QuickApp(TraxkBandApp.APP, "Traxk")
        use()
        listen()
        assertTrue("the apps weren't asked for", await { app.features.files.apps.value != null })
    }

    private fun outOfReach() {
        band.carryAway()
        assertTrue("${app.bandManager.link.value}", await { app.bandManager.link.value !is LinkState.Connected })
    }

    private fun inReach() {
        band.turnOn()
        connected()
    }

    private val turn get() = band.miniApps.running(MapsNavigation.NAV_APP)?.page

    private fun bandShows(what: String?) {
        val fine = await { turn == what }
        assertTrue("Navigate shows $turn and not $what, asked ${band.commands.takeLast(40)}", fine)
    }

    @Test
    fun `directions open on the band and follow the phone to the end`() {
        start()
        maps("300 m", "Rua A")
        bandShows("300 m Rua A")
        maps("200 m", "Rua A")
        bandShows("200 m Rua A")
        arrived()
        bandShows(null)
    }

    @Test
    fun `directions begun out of reach are on the band once it is back`() {
        start()
        outOfReach()
        maps("300 m", "Rua A")
        inReach()
        bandShows("300 m Rua A")
    }

    @Test
    fun `the band shows the turn of now after a lost connection`() {
        start()
        maps("300 m", "Rua A")
        bandShows("300 m Rua A")
        outOfReach()
        assertEquals("off", turn)
        maps("50 m", "Rua B")
        inReach()
        bandShows("50 m Rua B")
    }

    @Test
    fun `the band shows the turn of now after a lost connection though it doesn't say which apps it has`() {
        start()
        maps("300 m", "Rua A")
        bandShows("300 m Rua A")
        outOfReach()
        maps("50 m", "Rua B")
        band.deafTo += "20/0"
        inReach()
        bandShows("50 m Rua B")
    }

    @Test
    fun `directions that ended out of reach end on the band once it is back`() {
        start()
        maps("300 m", "Rua A")
        bandShows("300 m Rua A")
        outOfReach()
        arrived()
        inReach()
        bandShows(null)
    }

    /** At a red light Maps has nothing new to say, and Android closes the app whenever it wants to. */
    @Test
    fun `directions go on on the band after Android closed the app`() {
        start()
        maps("300 m", "Rua A")
        bandShows("300 m Rua A")
        val wrist = band.miniApps.running(MapsNavigation.NAV_APP)
        listener = null
        closedByAndroid()
        listen()
        open()
        connected()
        bandShows("300 m Rua A")
        assertTrue("told that directions were over: ${wrist?.heard}", wrist!!.heard.none { it.getString("t") in setOf("end", "idle") })
    }

    @Test
    fun `directions turned off on the phone leave the band at once`() {
        start()
        maps("300 m", "Rua A")
        bandShows("300 m Rua A")
        app.features.update { it.copy(navOn = false) }
        bandShows(null)
    }

    // --- Traxk ---

    /** 7 h 25 min asleep, up half an hour ago. */
    private fun sleepWell() {
        band.memory.sleep = listOf(BandSleep(System.currentTimeMillis() / 1000 - 8 * 3600, listOf(1 to 60, 2 to 90, 1 to 120, 3 to 60, 0 to 5, 1 to 115)))
    }

    private fun nights() = band.miniApps.running(TraxkBandApp.APP)?.heard.orEmpty().filter { it.getString("t") == "night" }

    @Test
    fun `Traxk on the band has the night that Hoje shows`() {
        atHour(8)
        sleepWell()
        start()
        assertTrue("no night", await { app.features.health.store.sleeps(0, Long.MAX_VALUE).isNotEmpty() })
        assertSees(formatMinutes(7 * 60 + 25).replace('\u00a0', ' '))
        band.miniApps.open(TraxkBandApp.APP)
        assertTrue("Traxk heard ${band.miniApps.running(TraxkBandApp.APP)?.heard}", await { nights().isNotEmpty() })
        assertEquals(7 * 60 + 25, nights().last().getInt("m"))
    }

    /** Opened on the wrist as soon as one is up: the phone hasn't fetched the night yet. */
    @Test
    fun `Traxk opened before the phone had the night gets it as soon as it is in`() {
        atHour(8)
        start()
        sleepWell()
        band.miniApps.open(TraxkBandApp.APP)
        assertTrue("Traxk heard ${band.miniApps.running(TraxkBandApp.APP)?.heard}", await { nights().any { it.has("m") } })
        assertEquals(7 * 60 + 25, nights().last().getInt("m"))
    }

    private companion object {
        const val MAPS = "com.google.android.apps.maps"
    }
}
