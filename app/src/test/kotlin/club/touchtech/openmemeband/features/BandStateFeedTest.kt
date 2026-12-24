package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.PhoneUse.Ask
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.roundToInt

/** Whether the wearer sleeps: from the band's own word where it gives one, else from its questions about the phone. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BandStateFeedTest {
    private val band = FakeBandLink()

    /** What was said, and how many minutes ago it was so. */
    private val said = mutableListOf<Pair<Boolean?, Int>>()
    private lateinit var feed: BandStateFeed

    private fun TestScope.connect() {
        feed = BandStateFeed(band, backgroundScope, onAsleep = { asleep, at -> said += asleep to ((System.currentTimeMillis() / 1000.0 - at) / 60).roundToInt() })
        feed.onReady()
        runCurrent()
    }

    /** With the phone awake. */
    private fun TestScope.later(minutes: Int) = repeat(minutes * 4) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        advanceTimeBy(15_000)
        runCurrent()
    }

    private fun assertSaid(vararg expected: Pair<Boolean?, Int>) {
        assertEquals(expected.toList(), said)
        said.clear()
    }

    private val asleep get() = feed.state.value?.asleep

    private fun state(charging: Boolean? = null, worn: Boolean? = null, asleep: Boolean? = null) = feed.onBand(Incoming.BandState(DeviceState(charging, worn, asleep)))

    @Test
    fun `asleep a quarter of an hour after the band asked about the phone, and up once it has heard enough`() = runTest {
        connect()
        later(minutes = 4)
        assertSaid(false to 0)
        feed.onBand(Ask.WATCH)
        later(minutes = 14)
        assertSaid()
        assertEquals(false, asleep)
        later(minutes = 1)
        assertSaid(true to 0)
        assertEquals(true, asleep)
        feed.onBand(Ask.STOP_WATCHING)
        assertSaid(false to 0)
        assertEquals(false, asleep)
    }

    @Test
    fun `a phone that slept through it finds out as soon as someone wants to know`() = runTest {
        connect()
        feed.onBand(Ask.WATCH)
        assertSaid(false to 0)
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(5))
        assertEquals(false, asleep)
        feed.look()
        assertEquals(true, asleep)
        assertSaid(true to 5 * 60 - 15)
    }

    @Test
    fun `out of reach nobody knows`() = runTest {
        connect()
        feed.onBand(Ask.WATCH)
        later(minutes = 15)
        said.clear()
        feed.onDisconnected()
        assertNull(feed.state.value)
        later(minutes = 60)
        feed.onDisconnected()
        assertSaid(null to 0)
    }

    /** The app gets to it some seconds after the login, when the settings have been asked for. */
    @Test
    fun `the silence of a band that has left again says nothing`() = runTest {
        band.lose()
        connect()
        later(minutes = 10)
        assertSaid()
    }

    @Test
    fun `a band that says it by itself is taken at its word`() = runTest {
        connect()
        state(asleep = true)
        feed.onBand(Ask.WATCH)
        later(minutes = 20)
        assertEquals(true, asleep)
        state(asleep = false)
        later(minutes = 20)
        assertEquals(false, asleep)
        assertEquals(listOf(true, false), said.map { it.first })
        feed.onDisconnected()
        said.clear()
        feed.onReady()
        later(minutes = 4)
        assertSaid(false to 0)
    }

    @Test
    fun `what else changes says nothing of sleep`() = runTest {
        connect()
        feed.onBand(Ask.WATCH)
        later(minutes = 15)
        said.clear()
        state(charging = true)
        assertSaid()
        assertEquals(DeviceState(charging = true, worn = null, asleep = true), feed.state.value)
    }

    /** Each System request too many may cost another one its answer (docs/protocol/spec-band-settings-extra.md §8). */
    @Test
    fun `only a band that has answered how it is gets asked again`() = runTest {
        connect()
        later(minutes = 5)
        assertEquals(3, band.count("2/78"))
        feed.onBand(Ask.WATCH)
        state(charging = true)
        feed.refresh()
        assertEquals(3, band.count("2/78"))
        assertEquals("Band state answered: false; changes seen: 1", feed.report().single())
        state(charging = false, worn = true, asleep = false)
        feed.refresh()
        assertEquals(4, band.count("2/78"))
    }
}
