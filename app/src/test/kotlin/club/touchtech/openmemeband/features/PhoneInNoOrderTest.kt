package club.touchtech.openmemeband.features

import android.Manifest
import android.app.Application
import android.os.Looper
import club.touchtech.openmemeband.data.BandFromPhone
import club.touchtech.openmemeband.data.BandWeather
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.data.PhoneCalendar
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * Events, favourite contacts and weather are on the wrist only because the phone sent them. The phone changes, and the internet
 * and the band come and go, in an order drawn from a seed. Once all is quiet the wrist has what the phone has, and nothing else.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PhoneInNoOrderTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val agenda by lazy { PhoneCalendar.setUp() }
    private val people by lazy { PhoneContacts.setUp() }

    private inner class Life(private val test: TestScope, private val seed: Int) {
        private val random = Random(seed)
        private val done = mutableListOf<String>()
        private val now get() = test.testScheduler.currentTime
        private val start = Instant.parse("2026-12-20T15:00:00Z")
        private val clock = { start.plusMillis(now) }

        private var phone = FeatureState()
        private val sky = OpenMeteo(clock)
        private val degrees = mutableMapOf<WeatherPlace, Int>()
        private var made = 0

        private val link = FakeBandLink().apply { onSend = ::arrived }
        private val wrist = BandFromPhone()
        private val cards = BandWeather { code, name -> answer(Incoming.WeatherRequest(WeatherLocation(code, name))) }.apply { onlyReorders = seed % 4 == 0 }

        /** An internet that takes its time. */
        private val slow = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                test.backgroundScope.launch {
                    delay(random.nextLong(50, 20_000))
                    block.run()
                }
            }
        }
        private val weather = WeatherFeed(context, link, test.backgroundScope, { phone }, { change -> set(change) }, sky::answer, slow, clock)
        private val calendar = CalendarFeed(context, link, test.backgroundScope, { phone })
        private val contacts = BandContacts(context, link, test.backgroundScope, { phone })

        /** What the band says gets here in the order it was said, as long as the two stay in touch. */
        private var contact = 0
        private var lastSaid = 0L
        private var silentUntil = 0L

        init {
            for (name in listOf("calendar_feed", "favourite_contacts")) context.getSharedPreferences(name, Application.MODE_PRIVATE).edit().clear().commit()
            shadowOf(context).grantPermissions(*PERMISSIONS)
            listOf(agenda, people).forEach { it.forgetWatchers() }
            agenda.events.clear()
            people.starred.clear()
            PLACES.forEach { warm(it) }
            calendar.start()
            contacts.start()
            test.backgroundScope.launch {
                while (true) {
                    delay(15 * 60_000L)
                    if (link.isReady && !link.gone) cards.askForWeather()
                }
            }
            // The part of FeatureHub.
            test.backgroundScope.launch {
                while (true) {
                    delay(5 * 60_000L)
                    if (link.isReady) weather.keepFresh()
                }
            }
            greeted()
        }

        private fun warm(place: WeatherPlace) = random.nextInt(-9, 40).let {
            degrees[place] = it
            sky[place] = it
        }

        private fun arrived(bytes: ByteArray) {
            val command = FakeBandLink.commandOf(bytes)
            val message = Message(bytes)
            if (!cards.hears(command, message)) (wrist.take(command, message) ?: cards.take(command, message))?.invoke()
            if (command == "10/5") answer(Incoming.WeatherLocations(cards.places.map { WeatherLocation(it.first, it.second) }, status = 0))
        }

        private fun answer(event: Incoming) {
            if (now < silentUntil) return
            val before = contact
            lastSaid = maxOf(lastSaid, now + random.nextInt(20, 700))
            test.backgroundScope.launch {
                delay(lastSaid - now)
                if (contact == before) weather.onBand(event)
            }
        }

        private fun set(change: (FeatureState) -> FeatureState) {
            val before = phone
            phone = change(phone)
            fun FeatureState.weather() = listOf(weatherOn, weatherPlace, weatherCities, fahrenheit)
            if (link.isReady && before.weather() != phone.weather()) weather.onReady()
            if (before.calendarOn != phone.calendarOn) calendar.refresh()
            if (before.favouritesOn != phone.favouritesOn) contacts.refresh()
        }

        private fun greeted() {
            cards.askForWeather()
            pass(1_500)
            weather.onReady()
            calendar.onReady()
            contacts.onReady()
        }

        private fun pass(ms: Long) {
            var left = ms
            while (left > 0) {
                val step = minOf(left, 60_000L)
                ShadowSystemClock.advanceBy(Duration.ofMillis(step))
                shadowOf(Looper.getMainLooper()).idle()
                test.advanceTimeBy(step)
                test.runCurrent()
                left -= step
            }
        }

        private fun note(what: String) {
            done += "${now / 1000} s: $what"
        }

        private fun <T> MutableList<T>.addOrRemove(new: () -> T) {
            if (isEmpty() || random.nextInt(3) > 0) this += new() else removeAt(random.nextInt(size))
        }

        /** Something on the phone, by its user or not. */
        private fun change() {
            when (random.nextInt(18)) {
                0, 1 -> set { it.copy(weatherOn = !it.weatherOn) }.also { note("weather ${phone.weatherOn}") }
                2, 3 -> PLACES.random(random).let { place -> set { it.copy(weatherPlace = place) }.also { note("weather of ${place.name}") } }
                4 -> set { it.copy(fahrenheit = !it.fahrenheit) }.also { note("fahrenheit ${phone.fahrenheit}") }
                5 -> sky.down = !sky.down.also { note(if (it) "internet" else "no internet") }
                6 -> PLACES.forEach(::warm).also { note("now $degrees") }
                7, 8 -> {
                    agenda.events.addOrRemove { PhoneCalendar.Event("Event ${++made}", System.currentTimeMillis() / 1000 + 3_600L * random.nextInt(1, 200)) }
                    agenda.changed()
                    note("events ${agenda.events.map { it.title }}")
                }
                9 -> set { it.copy(calendarOn = !it.calendarOn) }.also { note("calendar ${phone.calendarOn}") }
                10 -> {
                    people.starred.addOrRemove { "Person ${++made}" to "+55119${random.nextInt(10_000_000, 99_999_999)}" }
                    people.changed()
                    note("starred ${people.starred.map { it.first }}")
                }
                11 -> set { it.copy(favouritesOn = !it.favouritesOn) }.also { note("favourites ${phone.favouritesOn}") }
                12 -> {
                    val which = PERMISSIONS.random(random)
                    if (allowed(which)) shadowOf(context).denyPermissions(which) else shadowOf(context).grantPermissions(which)
                    calendar.onAppOpened()
                    contacts.onAppOpened()
                    note("${which.substringAfterLast('.')} ${allowed(which)}")
                }
                13 -> test.backgroundScope.launch { weather.pushFresh(force = true) }.also { note("send the weather now") }
                14, 15 -> PLACES.random(random).let { place ->
                    set { if (place in it.weatherCities) it.copy(weatherCities = it.weatherCities - place) else it.withCity(place) }
                    note("cities ${phone.weatherCities.map { it.name }}")
                }
                16 -> set { it.copy(weatherCities = it.weatherCities.shuffled(random)) }.also { note("cities ${phone.weatherCities.map { it.name }}") }
                17 -> PLACES.random(random).let { place -> set { it.withMainCity(place) }.also { note("main city ${place.name}, cities ${phone.weatherCities.map { it.name }}") } }
            }
        }

        private fun allowed(permission: String) = context.checkSelfPermission(permission) == 0

        fun act() {
            when (random.nextInt(8)) {
                0 -> {
                    note("out of reach")
                    link.gone = true
                    contact++
                    repeat(random.nextInt(4)) {
                        change()
                        pass(random.nextLong(5_000))
                    }
                    link.lose()
                    weather.onDisconnected()
                    calendar.onDisconnected()
                    contacts.onDisconnected()
                    note("out of touch")
                    repeat(random.nextInt(4)) {
                        change()
                        pass(random.nextLong(if (random.nextBoolean()) 5_000 else 3 * 3_600_000L))
                    }
                    link.isReady = true
                    note("back")
                    greeted()
                }
                1 -> {
                    silentUntil = now + random.nextLong(1_000, 20_000)
                    note("silent until ${silentUntil / 1000} s")
                }
                2 -> pass(random.nextLong(50 * 60_000L))
                else -> change()
            }
            pass(random.nextLong(if (random.nextInt(4) > 0) 2_000 else 60_000))
        }

        /** The app looks at the weather every five minutes, and asks for it anew every half hour. */
        fun check() {
            silentUntil = 0
            sky.down = false
            pass(LOOK)
            compare { weather.snapshots.value[it]?.current?.temperatureC }
            pass(30 * 60_000L)
            compare(degrees::get)
        }

        private fun compare(degrees: (WeatherPlace) -> Any?) {
            // A new day too gets to the wrist with the next look.
            if (clock().atZone(ZoneId.systemDefault()).toLocalTime() < LocalTime.of(0, 7)) pass(LOOK)
            val story = "seed $seed after\n${done.joinToString("\n")}"
            val cities = phone.citiesOnBand()
            if (cities.isEmpty()) {
                assertEquals("ours are gone, $story", emptyList<Any>(), cards.places.filter { it.first.startsWith("omb:") })
            } else {
                assertEquals("cities, $story", cities.map { it.onBand.name to degrees(it.place) }, cards.cards.map { it.name to it.degrees })
                assertEquals("today, $story", List(cities.size) { OpenMeteo.high(clock().atZone(ZoneId.systemDefault()).toLocalDate()) }, cards.cards.map { it.highs.firstOrNull() })
                assertEquals("units, $story", phone.fahrenheit, cards.fahrenheit)
            }
            val events = agenda.events.takeIf { phone.calendarOn && allowed(Manifest.permission.READ_CALENDAR) }.orEmpty().sortedBy { it.start }.map { it.title }
            assertEquals("events, $story", events, wrist.events.map { it.title })
            val favourites = people.starred.takeIf { phone.favouritesOn && allowed(Manifest.permission.READ_CONTACTS) }.orEmpty().sortedBy { it.first }.take(10)
            assertEquals("contacts, $story", favourites, wrist.favourites)
        }
    }

    @Test
    fun `the wrist ends with what the phone has`() = repeat(SEEDS) { seed ->
        runTest {
            val life = Life(this, seed)
            repeat(4) {
                repeat(10) { life.act() }
                life.check()
            }
        }
    }

    private companion object {
        const val SEEDS = 200
        const val LOOK = 7 * 60_000L
        val PLACES = listOf(
            WeatherPlace("São Paulo", -23.55, -46.63), WeatherPlace("Curitiba", -25.43, -49.27), WeatherPlace("Recife", -8.05, -34.9),
            WeatherPlace("Santa Maria, Rio Grande do Sul", -29.68, -53.81), WeatherPlace("Santa Maria, Distrito Federal", -16.02, -48.01),
        )
        val PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
    }
}
