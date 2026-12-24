package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandFromPhone
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the band is told of the weather when time, or its user, goes on between a request and its answer. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class WeatherFeedTest {
    private val here = WeatherPlace("São Paulo", -23.55, -46.63)
    private val there = WeatherPlace("Curitiba", -25.43, -49.27)
    private val day = LocalDate.of(2026, 12, 20)
    private var now = day.atTime(23, 50).atZone(ZoneId.systemDefault()).toInstant()
    private val sky = OpenMeteo { now }.also { it[here] = 28 }
    private var phone = FeatureState(weatherOn = true, weatherPlace = here)
    private val link = FakeBandLink()
    private val wrist = BandFromPhone { _, _ -> }

    private fun TestScope.feed(): WeatherFeed {
        val feed = WeatherFeed(
            RuntimeEnvironment.getApplication(), link, backgroundScope, { phone }, { phone = it(phone) },
            web = sky::answer, io = StandardTestDispatcher(testScheduler), clock = { now },
        )
        link.onSend = { bytes ->
            val command = FakeBandLink.commandOf(bytes)
            wrist.take(command, Message(bytes))?.invoke()
            if (command == "10/5") feed.onBand(Incoming.WeatherLocations(wrist.places.map { WeatherLocation(it.first, it.second) }, status = 0))
        }
        return feed
    }

    @Test
    fun `the first day on the wrist is today, minutes after midnight too`() = runTest {
        val feed = feed()
        feed.onReady()
        runCurrent()
        assertEquals(OpenMeteo.high(day), wrist.highs.firstOrNull())
        now = now.plusSeconds(20 * 60)
        feed.keepFresh()
        runCurrent()
        assertEquals(OpenMeteo.high(day.plusDays(1)), wrist.highs.firstOrNull())
    }

    @Test
    fun `degrees aren't filed under the city that was chosen while they were on their way`() = runTest {
        val feed = feed()
        sky.onAsked = {
            sky.onAsked = {}
            // Nobody has the weather of this one.
            phone = phone.copy(weatherPlace = there)
            feed.onReady()
        }
        feed.onReady()
        runCurrent()
        assertEquals("Curitiba", wrist.places.firstOrNull()?.second)
        assertNull("those of São Paulo", wrist.weather?.degrees)
    }

    @Test
    fun `weather switched off while it was on its way isn't sent`() = runTest {
        val feed = feed()
        sky.onAsked = { phone = phone.copy(weatherOn = false) }
        feed.onReady()
        runCurrent()
        assertEquals(0, link.count("10/0"))
    }

    @Test
    fun `a band that doesn't say what places it has is asked again, and not for ever`() = runTest {
        val feed = feed()
        link.onSend = {}
        feed.onReady()
        repeat(10) { feed.keepFresh() }
        assertEquals(4, link.count("10/5"))
        feed.onDisconnected()
        feed.onReady()
        feed.onBand(Incoming.WeatherLocations(emptyList(), status = 0))
        repeat(10) { feed.keepFresh() }
        assertEquals("asked again although it had answered", 5, link.count("10/5"))
    }
}
