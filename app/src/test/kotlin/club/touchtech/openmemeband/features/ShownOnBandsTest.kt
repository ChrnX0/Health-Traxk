package club.touchtech.openmemeband.features

import android.Manifest
import android.app.Application
import club.touchtech.openmemeband.data.BandFromPhone
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.PhoneCalendar
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the phone put on a band leaves it once it is switched off, on each band, and what another app put there stays. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ShownOnBandsTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private var phone = FeatureState(calendarOn = true, favouritesOn = true)
    private var hasFavourites = true
    private val link = FakeBandLink()
    private val daily = BandFromPhone()
    private val bench = BandFromPhone()

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
        PhoneCalendar.setUp().events += PhoneCalendar.Event("Dentista", System.currentTimeMillis() / 1000 + 7_200)
        PhoneContacts.setUp().starred += "Bia" to "+5511911111111"
    }

    private inner class Feeds(scope: TestScope) {
        val calendar = CalendarFeed(context, link, scope.backgroundScope, { phone })
        val contacts = BandContacts(context, link, scope.backgroundScope, { phone }) { hasFavourites }

        /** The phone goes from the band it had to this one. */
        fun wear(band: BandFromPhone) {
            calendar.onDisconnected()
            contacts.onDisconnected()
            link.address = if (band === daily) "AA:AA" else "BB:BB"
            link.onSend = { bytes -> band.take(FakeBandLink.commandOf(bytes), Message(bytes))?.invoke() }
            calendar.onReady()
            contacts.onReady()
        }

        fun switch(on: Boolean) {
            phone = phone.copy(calendarOn = on, favouritesOn = on)
            calendar.refresh()
            contacts.refresh()
        }
    }

    private fun assertShows(band: BandFromPhone, events: List<String>, people: List<String>) {
        assertEquals("events", events, band.events.map { it.title })
        assertEquals("contacts", people, band.favourites.map { it.first })
    }

    @Test
    fun `each band gives back what it was given, once it is in reach`() = runTest {
        val feeds = Feeds(this)
        feeds.wear(daily)
        feeds.wear(bench)
        assertShows(daily, listOf("Dentista"), listOf("Bia"))
        assertShows(bench, listOf("Dentista"), listOf("Bia"))
        feeds.switch(on = false)
        assertShows(bench, emptyList(), emptyList())
        feeds.wear(daily)
        assertShows(daily, emptyList(), emptyList())
        val sent = link.sent.size
        feeds.wear(bench)
        feeds.wear(daily)
        assertEquals("taken back twice", sent, link.sent.size)
    }

    @Test
    fun `what the app may no longer read leaves the band`() = runTest {
        val feeds = Feeds(this)
        feeds.wear(daily)
        shadowOf(context).denyPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
        feeds.wear(daily)
        assertShows(daily, emptyList(), emptyList())
    }

    @Test
    fun `a band without favourites is sent none, and none to take back`() = runTest {
        val feeds = Feeds(this)
        hasFavourites = false
        feeds.wear(daily)
        feeds.switch(on = false)
        feeds.switch(on = true)
        assertEquals(0, link.count("21/7"))
        // It can still ask who is calling.
        feeds.contacts.onBand(Incoming.ContactLookup("+5511911111111"))
        assertEquals(1, link.count("21/3"))
    }

    @Test
    fun `what another app put on the band stays`() = runTest {
        val feeds = Feeds(this)
        phone = FeatureState()
        feeds.wear(daily)
        feeds.switch(on = false)
        assertEquals(emptyList<String>(), link.commands)
    }
}
