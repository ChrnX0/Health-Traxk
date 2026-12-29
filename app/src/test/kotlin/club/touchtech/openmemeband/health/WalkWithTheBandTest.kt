package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The walk of six minutes and the band, from the hub that listens to it. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "pt-rBR")
class WalkWithTheBandTest {
    private val link = FakeBandLink()
    private val on get() = link.count("8/45")
    private val off get() = link.count("8/46")

    private fun TestScope.hub() = HealthHub(RuntimeEnvironment.getApplication(), link, backgroundScope).also { runCurrent() }

    private fun pulse(bpm: Int) = Incoming.Realtime(RealtimeStats(steps = 4_000, calories = 300, heartRate = bpm, standingHours = 3))

    @Test
    fun `it has the pulse with no other page open, and lets go of it`() = runTest {
        val hub = hub()
        hub.onBand(pulse(70))
        assertEquals("nobody watches, so the band is told to stop", 0 to 1, on to off)
        hub.walk.look(null)
        assertEquals(1 to 1, on to off)
        hub.onBand(pulse(88))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(88, hub.walk.state.value?.pulse)
        assertEquals("the band goes on", 1 to 1, on to off)
        hub.walk.leave()
        assertNull(hub.walk.state.value)
        assertEquals(1 to 2, on to off)
    }

    @Test
    fun `a page that watches the band keeps its stream after the walk`() = runTest {
        val hub = hub()
        hub.watchLive(true)
        val asked = on
        hub.walk.look(null)
        hub.walk.leave()
        assertEquals("nothing is stopped", 0, off)
        assertTrue(on >= asked)
        hub.watchLive(false)
        assertEquals(1, off)
    }

    @Test
    fun `the diagnostics tell of the last walk`() = runTest {
        assertTrue(hub().report().toString(), "Last walk of six minutes: none" in hub().report())
    }
}
