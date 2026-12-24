package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import club.touchtech.openmemeband.protocol.rules.Elapsed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Keeps the band's list of cities the same as [wanted], in the same order: none of another app, and none of ours once the weather
 * is off. The band says yes to a change whatever came of it (read in firmware 3.2.7), so only its list, asked for again, tells.
 * One that didn't take the list whole is given the cities one by one, and then left in peace until [onReady].
 */
internal class BandCities(
    private val connection: BandLink,
    private val wanted: () -> List<WeatherLocation>,
    private val now: () -> Long,
    /** The band has listed several cities of ours. */
    private val proved: () -> Unit,
) {
    private val _missing = MutableStateFlow<Set<String>>(emptySet())

    /** Codes of the cities the band didn't keep, in spite of being asked twice. */
    val missing: StateFlow<Set<String>> = _missing.asStateFlow()

    /** Questions that the band hasn't answered on this connection, when the last one was asked, and how often it was asked again for that. */
    private var unanswered = 0
    private var askedAt = 0L
    private var repeats = 0

    /** How often the list was put right since [onReady]. */
    private var changes = 0

    /** After login, and once [wanted] changes. */
    @Synchronized
    fun onReady() {
        repeats = 0
        changes = 0
        ask()
    }

    @Synchronized
    fun onDisconnected() {
        unanswered = 0
    }

    /** Asks for the list once more if the answer is long overdue, but not for ever. Whether it did. */
    @Synchronized
    fun askAgain(): Boolean {
        if (unanswered == 0 || repeats >= MAX_REPEATS || Elapsed.within(now(), askedAt, ANSWER_MS)) return false
        repeats++
        unanswered = 0
        ask()
        return true
    }

    private fun ask() {
        unanswered++
        askedAt = now()
        connection.send(Weather.locationsRequest(), "weather locations request")
    }

    /** The band has answered a question. False when it was asked another since, so that the answer is of no use. */
    @Synchronized
    fun answered(): Boolean {
        unanswered = maxOf(0, unanswered - 1)
        return unanswered == 0
    }

    /** Changes what is different on the band. */
    @Synchronized
    fun compare(list: Incoming.WeatherLocations) {
        val ours = wanted()
        val codes = ours.map { it.code }
        val listed = list.locations.map { it.code }
        when {
            // As long as the band has a city, it shows the last weather it was sent, however old.
            ours.isEmpty() -> remove(list.locations.filter { it.code.startsWith(OUR_CITIES) })
            list.status == 1 -> {
                LogBook.i("Band keeps a single weather location")
                add(ours.first())
                _missing.value = codes.drop(1).toSet()
                return
            }
            listed == codes -> if (codes.size > 1) proved()
            changes == 0 -> {
                changes = 1
                setAll(ours)
                return ask()
            }
            changes == 1 -> {
                changes = 2
                remove(list.locations.filter { it.code !in codes })
                ours.filter { it.code !in listed }.forEach(::add)
                setAll(ours)
                return ask()
            }
            else -> {
                _missing.value = codes.toSet() - listed.toSet()
                return LogBook.w("The band keeps ${listed.size} weather locations of the ${codes.size} it was sent")
            }
        }
        _missing.value = emptySet()
    }

    private fun setAll(cities: List<WeatherLocation>) = connection.send(Weather.setLocations(cities), "weather locations (${cities.size})")

    private fun add(city: WeatherLocation) = connection.send(Weather.addLocation(city), "weather location add")

    /** Only cities that are on the band's list: it makes the list as much shorter as it is told to, whether it had them or not. */
    private fun remove(cities: List<WeatherLocation>) {
        if (cities.isNotEmpty()) connection.send(Weather.removeLocations(cities), "remove ${cities.size} weather locations")
    }

    private companion object {
        const val MAX_REPEATS = 3

        /** An answer that takes longer is lost. */
        const val ANSWER_MS = 15_000L
    }
}
