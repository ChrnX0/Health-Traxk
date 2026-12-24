package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandWeather
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The band's list of cities becomes the user's, as far as the band goes along. */
class BandCitiesTest {
    private val saoPaulo = WeatherLocation("omb:1", "São Paulo")
    private val curitiba = WeatherLocation("omb:2", "Curitiba")
    private val lisboa = WeatherLocation("omb:3", "Lisboa")
    private var wanted = listOf(saoPaulo, curitiba, lisboa)
    private var now = 1_000_000L
    private var proven = false

    private val wrist = BandWeather { _, _ -> }
    private val link = FakeBandLink().apply { onSend = ::arrived }
    private val cities = BandCities(link, { wanted }, { now }, { proven = true })

    /** What the band answered and the app hasn't heard yet. */
    private val onTheWay = ArrayDeque<Incoming.WeatherLocations>()

    /** A band that knows nothing of lists of cities. */
    private var status = 0

    private fun arrived(bytes: ByteArray) {
        val command = FakeBandLink.commandOf(bytes)
        wrist.take(command, Message(bytes))?.invoke()
        if (command == "10/5") onTheWay += Incoming.WeatherLocations(wrist.places.map { WeatherLocation(it.first, it.second) }.takeIf { status == 0 }.orEmpty(), status)
    }

    private fun hear() = onTheWay.removeFirst().let { if (cities.answered()) cities.compare(it) }

    private fun hearAll() {
        while (onTheWay.isNotEmpty()) hear()
    }

    private fun connect() {
        cities.onReady()
        hearAll()
    }

    private fun onWrist() = wrist.places.map { it.second }

    @Test
    fun `the band's list becomes the user's, and what another app left there goes`() {
        connect()
        assertEquals(listOf("São Paulo", "Curitiba", "Lisboa"), onWrist())
        assertEquals(listOf("10/5", "10/6", "10/5"), link.commands)
    }

    @Test
    fun `a list that is right is left as it is`() {
        connect()
        link.sent.clear()
        connect()
        now += 60_000
        assertFalse(cities.askAgain(), "it has answered")
        assertEquals(listOf("10/5"), link.commands)
    }

    @Test
    fun `another order goes to the band, and a city that is gone leaves it`() {
        connect()
        wanted = listOf(lisboa, saoPaulo, curitiba)
        connect()
        assertEquals(listOf("Lisboa", "São Paulo", "Curitiba"), onWrist())
        wanted = listOf(lisboa, curitiba)
        connect()
        assertEquals(listOf("Lisboa", "Curitiba"), onWrist())
    }

    @Test
    fun `a band that takes no city from a whole list is given them one by one`() {
        wrist.onlyReorders = true
        connect()
        assertEquals(listOf("São Paulo", "Curitiba", "Lisboa"), onWrist())
        assertEquals(emptySet<String>(), cities.missing.value)
        wanted = listOf(curitiba, saoPaulo)
        connect()
        assertEquals(listOf("Curitiba", "São Paulo"), onWrist())
        assertEquals(3, link.count("10/7"), "each of them once")
    }

    @Test
    fun `a city the band has no room for is told, and the band is left in peace`() {
        wrist.room = 2
        connect()
        assertEquals(listOf("São Paulo", "Curitiba"), onWrist())
        assertEquals(setOf(lisboa.code), cities.missing.value)
        assertEquals(3, link.count("10/5"), "the list, before and after each try")
        assertEquals(2, link.count("10/6"))
        assertFalse(proven)
    }

    @Test
    fun `it is tried again at the next connection, and nothing is missing any more`() {
        wrist.room = 2
        connect()
        wrist.room = 10
        connect()
        assertEquals(listOf("São Paulo", "Curitiba", "Lisboa"), onWrist())
        assertEquals(emptySet<String>(), cities.missing.value)
    }

    @Test
    fun `the band has shown that it keeps several cities once it lists more than one`() {
        wanted = listOf(saoPaulo)
        connect()
        assertFalse(proven)
        wanted = listOf(saoPaulo, curitiba)
        cities.onReady()
        hear()
        assertFalse(proven, "it was only asked to")
        hear()
        assertTrue(proven)
    }

    @Test
    fun `a band without a list gets the main city`() {
        status = 1
        connect()
        assertEquals(listOf("10/5", "10/7"), link.commands)
        assertEquals(saoPaulo.code to saoPaulo.name, wrist.places.last())
        assertEquals(setOf(curitiba.code, lisboa.code), cities.missing.value)
    }

    @Test
    fun `with the weather off our cities go, and those of another app stay`() {
        connect()
        wrist.places += "accu:1" to "Elsewhere"
        wanted = emptyList()
        connect()
        assertEquals(listOf("Elsewhere"), onWrist())
        link.sent.clear()
        connect()
        assertEquals(listOf("10/5"), link.commands, "nothing to take off")
    }

    /** It makes its list as much shorter as it is told to, so it would drop one of another app the second time. */
    @Test
    fun `a city is taken off once`() {
        wanted = emptyList()
        cities.onReady()
        cities.onReady()
        hearAll()
        assertEquals(1, link.count("10/8"))
        assertEquals(listOf("Elsewhere"), onWrist())
    }

    @Test
    fun `a list asked for before a choice says nothing about it`() {
        connect()
        cities.onReady()
        wanted = listOf(curitiba)
        cities.onReady()
        link.sent.clear()
        hear()
        assertEquals(emptyList<String>(), link.commands)
        hear()
        assertEquals(listOf("Curitiba"), onWrist())
    }

    @Test
    fun `a band that doesn't answer is asked three times more, when the answer is long overdue`() {
        cities.onReady()
        now += 5_000
        assertFalse(cities.askAgain(), "it may still answer")
        repeat(10) {
            now += 15_000
            cities.askAgain()
        }
        assertEquals(4, link.count("10/5"))
        // Of the four, it heard the last.
        while (onTheWay.size > 1) onTheWay.removeFirst()
        hearAll()
        assertEquals(listOf("São Paulo", "Curitiba", "Lisboa"), onWrist())
        link.sent.clear()
        now += 60_000
        assertFalse(cities.askAgain(), "it has answered")
        assertEquals(emptyList<String>(), link.commands)
        cities.onDisconnected()
        cities.onReady()
        now += 15_000
        assertTrue(cities.askAgain(), "on another connection")
    }

    @Test
    fun `an answer that was given up and comes after all doesn't keep the next ones from being heard`() {
        cities.onReady()
        now += 15_000
        cities.askAgain()
        hearAll()
        assertEquals(listOf("São Paulo", "Curitiba", "Lisboa"), onWrist())
        wanted = listOf(curitiba)
        connect()
        assertEquals(listOf("Curitiba"), onWrist())
    }

    @Test
    fun `an answer that never came on one connection isn't waited for on the next`() {
        cities.onReady()
        onTheWay.clear()
        cities.onDisconnected()
        connect()
        assertEquals(listOf("São Paulo", "Curitiba", "Lisboa"), onWrist())
    }
}
