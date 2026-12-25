package club.touchtech.openmemeband.features

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import club.touchtech.openmemeband.data.BandWeather
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the band is told of the weather when time, or its user, goes on between a request and its answer. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class WeatherFeedTest {
    private val here = WeatherPlace("São Paulo", -23.55, -46.63)
    private val there = WeatherPlace("Curitiba", -25.43, -49.27)
    private val lisboa = WeatherPlace("Lisboa, Portugal", 38.72, -9.13)

    /** Nobody has the weather of this one. */
    private val nowhere = WeatherPlace("Nowhere", 1.0, 1.0)
    private val day = LocalDate.of(2026, 12, 20)
    private var now = at(12, 0)
    private val sky = OpenMeteo { now }.also { it[here] = 28 }
    private var phone = FeatureState(weatherOn = true, weatherPlace = here)
    private val link = FakeBandLink()
    private val wrist = BandWeather { _, _ -> }

    /** Runs whenever the feed looks at the settings. */
    private var onLook = {}

    private fun at(hour: Int, minute: Int, second: Int = 0, day: LocalDate = this.day): Instant = day.atTime(hour, minute, second).atZone(ZoneId.systemDefault()).toInstant()

    private fun TestScope.feed(proved: () -> Unit = {}): WeatherFeed {
        val feed = WeatherFeed(
            RuntimeEnvironment.getApplication(), link, backgroundScope, { onLook().let { phone } }, { phone = it(phone) },
            web = sky::answer, io = StandardTestDispatcher(testScheduler), clock = { now }, proved = proved,
        )
        link.onSend = { bytes ->
            val command = FakeBandLink.commandOf(bytes)
            if (!wrist.hears(command, Message(bytes))) wrist.take(command, Message(bytes))?.invoke()
            if (command == "10/5") feed.onBand(Incoming.WeatherLocations(wrist.places.map { WeatherLocation(it.first, it.second) }, status = 0))
        }
        return feed
    }

    @Test
    fun `the first day on the wrist is today, minutes after midnight too`() = runTest {
        now = at(23, 50)
        val feed = feed()
        feed.onReady()
        runCurrent()
        assertEquals(OpenMeteo.high(day), wrist.first?.highs?.firstOrNull())
        now = now.plusSeconds(20 * 60)
        feed.keepFresh()
        runCurrent()
        assertEquals(OpenMeteo.high(day.plusDays(1)), wrist.first?.highs?.firstOrNull())
    }

    @Test
    fun `the hours on the wrist begin with this one, and it is told when its weather is of`() = runTest {
        now = at(22, 10, 5)
        feed().onReady()
        runCurrent()
        assertEquals(listOf(22, 23, 0, 1), wrist.first?.hours?.take(4))
        assertEquals("2026-12-20T22:10:05-03:00", wrist.first?.at)
    }

    /** The band works out heights from it (read in firmware 3.2.7). Where the ground is high, the air presses less on it. */
    @Test
    fun `the air pressure on the wrist is that at sea level`() = runTest {
        feed().onReady()
        runCurrent()
        assertEquals(101_620f, wrist.seaPressure!!, 1f)
    }

    /** The screens read the clock every 15 seconds. */
    @Test
    fun `weather that came since a screen last read the clock is of now, over midnight too`() = runTest {
        val feed = feed()
        now = at(0, 0, 10, day.plusDays(1))
        feed.keepFresh()
        runCurrent()
        fun shown(secondsBehind: Long) = phone.weatherNow(feed.snapshots.value, now.minusSeconds(secondsBehind))?.current?.temperatureC
        assertEquals(28, shown(0))
        assertEquals(28, shown(15))
        assertNull("the clock was set back", shown(16))
    }

    @Test
    fun `degrees aren't filed under the city that was chosen while they were on their way`() = runTest {
        val feed = feed()
        sky.onAsked = {
            sky.onAsked = {}
            phone = phone.copy(weatherPlace = there)
            feed.onReady()
        }
        feed.onReady()
        runCurrent()
        assertEquals("Curitiba", wrist.places.firstOrNull()?.second)
        assertNull("those of São Paulo", wrist.first?.degrees)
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
        fun lookOften() = repeat(10) {
            now = now.plusSeconds(60)
            backgroundScope.launch { feed.keepFresh() }
            runCurrent()
        }
        lookOften()
        assertEquals(4, link.count("10/5"))
        assertEquals("the units may have got lost with it", 4, link.count("10/10"))
        feed.onDisconnected()
        feed.onReady()
        feed.onBand(Incoming.WeatherLocations(phone.citiesOnBand().map { it.onBand }, status = 0))
        lookOften()
        assertEquals("asked again although it had answered", 5, link.count("10/5"))
    }

    private fun TestScope.connect(feed: WeatherFeed) {
        feed.onReady()
        runCurrent()
    }

    private fun choose(vararg others: WeatherPlace) {
        sky[there] = 14
        sky[lisboa] = 19
        phone = phone.copy(weatherCities = others.toList())
    }

    /** The band asks for the weather of [place]. */
    private fun request(place: WeatherPlace) = Incoming.WeatherRequest(phone.citiesOnBand().single { it.place == place }.onBand)

    private fun cityOf(weather: ByteArray) = Message(weather).message(12)!!.message(2)!!.message(1)!!.text(3)

    /** What the weather page has of each city, in its order. */
    private fun onWrist() = wrist.cards.map { it.name to it.degrees }

    @Test
    fun `each city has its own weather on the wrist, the main one first`() = runTest {
        choose(there, lisboa)
        connect(feed())
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14, "Lisboa" to 19), onWrist())
        assertEquals(List(3) { OpenMeteo.high(day) }, wrist.cards.map { it.highs.firstOrNull() })
        assertEquals("the air of each", listOf(28, 14, 19), wrist.cards.map { it.air })
    }

    @Test
    fun `the weather of all of them is one request`() = runTest {
        choose(there, lisboa)
        val feed = feed()
        connect(feed)
        assertEquals(listOf(3), sky.asked)
        now = now.plusSeconds(31 * 60)
        sky[there] = 9
        feed.keepFresh()
        runCurrent()
        assertEquals(listOf(3, 3), sky.asked)
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 9, "Lisboa" to 19), onWrist())
    }

    @Test
    fun `a city that was added gets its weather, and that of the others isn't sent again`() = runTest {
        choose(there)
        val feed = feed()
        connect(feed)
        choose(there, lisboa)
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14, "Lisboa" to 19), onWrist())
        assertEquals("one for each city", 3, link.count("10/0"))
        assertEquals("the new one alone", listOf(2, 1), sky.asked)
    }

    @Test
    fun `a city that comes to be called something else on the wrist has its weather there too`() = runTest {
        val illinois = WeatherPlace("Springfield, Illinois", 39.80, -89.64)
        val missouri = WeatherPlace("Springfield, Missouri", 37.21, -93.29)
        sky[illinois] = -3
        sky[missouri] = 2
        phone = phone.copy(weatherCities = listOf(illinois))
        val feed = feed()
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Springfield" to -3), onWrist())
        phone = phone.copy(weatherCities = listOf(illinois, missouri))
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Springfield, Illinois" to -3, "Springfield, Missouri" to 2), onWrist())
    }

    @Test
    fun `another main city keeps the weather of all, and asks nobody for it`() = runTest {
        choose(there, lisboa)
        val feed = feed()
        connect(feed)
        phone = phone.withMainCity(lisboa)
        connect(feed)
        assertEquals(listOf("Lisboa" to 19, "Curitiba" to 14, "São Paulo" to 28), onWrist())
        assertEquals(listOf(3), sky.asked)
    }

    /** At once after connecting, and every 15 minutes. */
    @Test
    fun `the band is sent the weather of the city it asks for, and of no other`() = runTest {
        choose(there, lisboa)
        val feed = feed()
        connect(feed)
        val curitiba = request(there)
        now = now.plusSeconds(15 * 60)
        val before = link.sent.size
        feed.onBand(curitiba)
        runCurrent()
        assertEquals(listOf("10/0", "10/1", "10/2"), link.commands.drop(before))
        assertEquals("the city asked for", "Curitiba", cityOf(link.sent.last()))
        feed.onBand(curitiba)
        runCurrent()
        assertEquals("asked twice in a row", before + 3, link.sent.size)
        now = now.plusSeconds(45)
        feed.onBand(curitiba)
        runCurrent()
        assertEquals("and once more in less than a minute", before + 3, link.sent.size)
    }

    @Test
    fun `what the band is sent as it connects isn't sent again when it asks for it, nor when the settings are gone through again`() = runTest {
        choose(there)
        val feed = feed()
        connect(feed)
        feed.onBand(request(here))
        feed.onBand(request(there))
        runCurrent()
        assertEquals(2, link.count("10/0"))
        now = now.plusSeconds(5 * 60)
        connect(feed)
        assertEquals(2, link.count("10/0"))
    }

    @Test
    fun `what went over a link that is gone is sent again over the next`() = runTest {
        val feed = feed()
        connect(feed)
        feed.onBand(request(here))
        runCurrent()
        assertEquals(1, link.count("10/0"))
        feed.onDisconnected()
        feed.onBand(request(here))
        runCurrent()
        assertEquals(2, link.count("10/0"))
    }

    @Test
    fun `the weather of somebody else's city is nobody's business`() = runTest {
        feed().onBand(Incoming.WeatherRequest(WeatherLocation("accu:3352053", "Elsewhere")))
        runCurrent()
        assertEquals(emptyList<Int>(), sky.asked)
    }

    @Test
    fun `a list that was asked for before a city was added says nothing about it`() = runTest {
        choose(there)
        val feed = feed()
        connect(feed)
        val before = Incoming.WeatherLocations(phone.citiesOnBand().map { it.onBand }, status = 0)
        // It takes its time.
        link.onSend = {}
        feed.onReady()
        choose(there, lisboa)
        feed.onReady()
        link.sent.clear()
        feed.onBand(before)
        runCurrent()
        assertEquals(emptyList<String>(), link.commands)
    }

    /** The band gives the place of its weather to another. */
    @Test
    fun `a city that was taken off and put back has its weather again`() = runTest {
        choose(there)
        val feed = feed()
        connect(feed)
        choose(lisboa)
        connect(feed)
        choose(there, lisboa)
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14, "Lisboa" to 19), onWrist())
    }

    @Test
    fun `what the band asks for as it connects isn't sent twice`() = runTest {
        choose(there, lisboa)
        connect(feed())
        // Another run of the app: it knows nothing, and the band has its list.
        val feed = feed()
        sky.asked.clear()
        link.sent.clear()
        wrist.places.forEach { (code, name) -> feed.onBand(Incoming.WeatherRequest(WeatherLocation(code, name))) }
        runCurrent()
        assertEquals(3, link.count("10/0"))
        connect(feed)
        assertEquals(3, link.count("10/0"))
        assertEquals(listOf(3), sky.asked)
    }

    @Test
    fun `a city that nobody has the weather of doesn't keep the others from theirs`() = runTest {
        choose(nowhere, lisboa)
        val feed = feed()
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Nowhere" to null, "Lisboa" to 19), onWrist())
        assertEquals(setOf(nowhere), feed.failedFor.value)
        sky[nowhere] = 3
        feed.keepFresh()
        runCurrent()
        assertEquals(listOf("São Paulo" to 28, "Nowhere" to 3, "Lisboa" to 19), onWrist())
        assertEquals("only the one that is missing", listOf(3, 1), sky.asked)
        assertEquals(emptySet<WeatherPlace>(), feed.failedFor.value)
    }

    @Test
    fun `a city added right after another failed doesn't wait because of it`() = runTest {
        choose(nowhere)
        val feed = feed()
        connect(feed)
        choose(nowhere, lisboa)
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Nowhere" to null, "Lisboa" to 19), onWrist())
    }

    /** Taking one off can be undone. */
    @Test
    fun `of a city that is gone nothing is left after half an hour`() = runTest {
        choose(there, nowhere)
        val feed = feed()
        connect(feed)
        choose()
        connect(feed)
        assertEquals(setOf(here, there), feed.snapshots.value.keys)
        now = now.plusSeconds(31 * 60)
        feed.keepFresh()
        assertEquals(setOf(here), feed.snapshots.value.keys)
        assertEquals(emptySet<WeatherPlace>(), feed.failedFor.value)
    }

    @Test
    fun `without the internet, all that the band asks for at once is one attempt`() = runTest {
        choose(there, lisboa)
        connect(feed())
        val feed = feed()
        sky.asked.clear()
        sky.down = true
        wrist.places.forEach { (code, name) -> feed.onBand(Incoming.WeatherRequest(WeatherLocation(code, name))) }
        connect(feed)
        assertEquals(listOf(3), sky.asked)
        feed.keepFresh()
        assertEquals("the user or the clock wants it now", listOf(3, 3), sky.asked)
        now = now.plusSeconds(15 * 60)
        feed.onBand(Incoming.WeatherRequest(phone.citiesOnBand().last().onBand))
        runCurrent()
        assertEquals("the band asks again much later", listOf(3, 3, 3), sky.asked)
    }

    @Test
    fun `without the internet all have failed, and with it again none has`() = runTest {
        choose(there)
        sky.down = true
        var requests = 0
        sky.onAsked = { requests++ }
        val feed = feed()
        connect(feed)
        assertEquals(setOf(here, there), feed.failedFor.value)
        assertEquals("the service of the air isn't tried after the other", 1, requests)
        assertEquals(listOf("São Paulo" to null, "Curitiba" to null), onWrist())
        sky.down = false
        feed.keepFresh()
        runCurrent()
        assertEquals(emptySet<WeatherPlace>(), feed.failedFor.value)
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14), onWrist())
    }

    @Test
    fun `without the internet the last weather stays on the screens for an hour, and what is old isn't sent as new`() = runTest {
        val feed = feed()
        connect(feed)
        sky.down = true
        now = now.plusSeconds(31 * 60)
        feed.onDisconnected()
        connect(feed)
        assertEquals(1, link.count("10/0"))
        assertEquals(28, phone.weatherNow(feed.snapshots.value, now)?.current?.temperatureC)
        assertNull(phone.weatherNow(feed.snapshots.value, now.plusSeconds(30 * 60)))
    }

    @Test
    fun `what came while the band was away is sent when it is back`() = runTest {
        val feed = feed()
        connect(feed)
        link.isReady = false
        feed.onDisconnected()
        sky[here] = 30
        feed.pushFresh(force = true)
        assertEquals(30, phone.weatherNow(feed.snapshots.value, now)?.current?.temperatureC)
        assertEquals(listOf("São Paulo" to 28), onWrist())
        link.isReady = true
        connect(feed)
        assertEquals(listOf("São Paulo" to 30), onWrist())
        assertEquals(listOf(1, 1), sky.asked)
    }

    @Test
    fun `with the weather off the screens have none, and the band isn't told in what units it goes`() = runTest {
        choose(nowhere)
        val feed = feed()
        connect(feed)
        assertEquals(1, link.count("10/10"))
        phone = phone.copy(weatherOn = false)
        connect(feed)
        assertEquals(1, link.count("10/10"))
        assertNull(phone.weatherNow(feed.snapshots.value, now))
        assertFalse(phone.weatherFailed(feed.failedFor.value, nowhere))
    }

    @Test
    fun `a city the band has no room for isn't sent its weather, and is told`() = runTest {
        choose(there, lisboa)
        wrist.room = 2
        val feed = feed()
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14), onWrist())
        assertEquals(2, link.count("10/0"))
        assertEquals(setOf(phone.citiesOnBand().last().onBand.code), feed.missing.value)
        wrist.room = 10
        connect(feed)
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14, "Lisboa" to 19), onWrist())
        assertEquals(emptySet<String>(), feed.missing.value)
    }

    @Test
    fun `weather for a city the band didn't have yet is sent once it has it`() = runTest {
        choose(there, lisboa)
        wrist.onlyReorders = true
        connect(feed())
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14, "Lisboa" to 19), onWrist())
    }

    /** The band keeps the weather of a city that isn't on its list only until that of the next one comes. */
    @Test
    fun `weather that the page sends while the band's list is looked at reaches every city`() = runTest {
        choose(there, lisboa)
        val feed = feed()
        // It is here already, and goes out at once.
        link.isReady = false
        feed.keepFresh()
        runCurrent()
        link.isReady = true
        val page = Thread { runBlocking { feed.pushFresh() } }
        val band = link.onSend
        link.onSend = { bytes ->
            if (FakeBandLink.commandOf(bytes) == "10/5") {
                link.onSend = band
                onLook = {
                    onLook = {}
                    page.start()
                    repeat(5_000) { if (page.isAlive && page.state != Thread.State.BLOCKED) Thread.sleep(1) }
                }
            }
            band(bytes)
        }
        connect(feed)
        page.join()
        assertEquals(listOf("São Paulo" to 28, "Curitiba" to 14, "Lisboa" to 19), onWrist())
    }

    @Test
    fun `sent by hand, all of it is asked for and sent anew`() = runTest {
        choose(there)
        val feed = feed()
        connect(feed)
        sky[here] = 30
        sky[there] = 15
        feed.pushFresh(force = true)
        runCurrent()
        assertEquals(listOf("São Paulo" to 30, "Curitiba" to 15), onWrist())
        assertEquals(listOf(2, 2), sky.asked)
        sky.down = true
        feed.pushFresh(force = true)
        assertEquals("the same again, with nothing newer to be had", 6, link.count("10/0"))
    }

    @Test
    fun `only the city the phone is followed to is said to be where the phone is`() = runTest {
        choose(there)
        connect(feed())
        assertEquals("none is followed", listOf(false, false), wrist.cards.map { it.isHere })
        phone = phone.copy(weatherFollow = true)
        connect(feed())
        assertEquals(listOf(true, false), wrist.cards.map { it.isHere })
    }

    /** Where Android last saw the phone. */
    private fun phoneIsIn(place: WeatherPlace) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(
            LocationManager.NETWORK_PROVIDER,
            Location(LocationManager.NETWORK_PROVIDER).apply {
                latitude = place.latitude
                longitude = place.longitude
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
    }

    private fun isMainCity(place: WeatherPlace) = phone.weatherPlace?.let { it.latitude to it.longitude } == place.latitude to place.longitude

    @Test
    fun `the phone is looked for when the band asks for the main city, and not once more for each of the others`() = runTest {
        choose(there)
        phone = phone.copy(weatherFollow = true)
        val feed = feed()
        connect(feed)
        phoneIsIn(lisboa)
        val main = request(here)
        feed.onBand(request(there))
        runCurrent()
        assertTrue(isMainCity(here))
        feed.onBand(main)
        runCurrent()
        assertTrue(isMainCity(lisboa))
    }

    @Test
    fun `a phone that couldn't be found is looked for again`() = runTest {
        phone = FeatureState(weatherOn = true, weatherFollow = true)
        val feed = feed()
        connect(feed)
        assertNull(phone.weatherPlace)
        phoneIsIn(there)
        feed.keepFresh()
        assertTrue(isMainCity(there))
    }

    @Test
    fun `with the weather off nobody looks for the phone`() = runTest {
        phone = FeatureState(weatherFollow = true)
        phoneIsIn(there)
        feed().keepFresh()
        assertNull(phone.weatherPlace)
    }

    @Test
    fun `a city is searched for by the beginning of its name, and there may be none or several`() = runTest {
        val brazil = WeatherPlace("Santa Maria, Rio Grande do Sul, Brasil", -29.68, -53.81)
        val azores = WeatherPlace("Santa Maria, Açores, Portugal", 36.97, -25.1)
        sky[brazil] = 20
        sky[azores] = 16
        assertEquals(listOf(brazil, azores), feed().search(" santa m "))
        assertEquals(emptyList<WeatherPlace>(), feed().search("Xyz"))
    }

    @Test
    fun `a city named after its state is not called by the same name twice`() = runTest {
        sky[WeatherPlace("São Paulo, São Paulo, Brasil", -23.5475, -46.6361)] = 22
        assertEquals(listOf(WeatherPlace("São Paulo, Brasil", -23.5475, -46.6361)), feed().search("São Paulo, S"))
    }

    @Test
    fun `the band has kept several cities once it lists them`() = runTest {
        var proven = 0
        val feed = feed { proven++ }
        connect(feed)
        assertEquals(0, proven)
        choose(there)
        connect(feed)
        assertEquals(1, proven)
    }
}
