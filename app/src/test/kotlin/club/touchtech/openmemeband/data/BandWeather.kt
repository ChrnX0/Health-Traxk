package club.touchtech.openmemeband.data

import java.util.concurrent.CopyOnWriteArrayList

/**
 * The weather of the simulated band, kept as firmware 3.2.7 keeps it (docs/protocol/spec-weather-music-schedule.md §1): a list of
 * cities, and the weather of ten, each under the code of its city. It [asks] for the weather of each by its code and name.
 */
class BandWeather(private val asks: (code: String, name: String) -> Unit) {
    /** Code and name of each city, in the order it shows them. At first, what another app left on it. */
    val places = CopyOnWriteArrayList(listOf("accu:3352053" to "Elsewhere", "omb:0000" to "Weather"))

    /** How many cities it keeps. */
    @Volatile var room = 10

    /** A band that takes the order of a list it is sent, but no city that it didn't have. */
    @Volatile var onlyReorders = false

    @Volatile var fahrenheit = false
        private set

    /** The air pressure at sea level, in pascals, that came with the weather of the first city. It works out heights from it. */
    @Volatile var seaPressure: Float? = null
        private set

    /** What its page has of a city: nothing but the name, before it is sent its weather. [at] is when that weather is of, as it was told. */
    data class Card(
        val name: String,
        val degrees: Int? = null,
        val highs: List<Int> = emptyList(),
        val hours: List<Int> = emptyList(),
        val isHere: Boolean = false,
        val air: Int? = null,
        val at: String? = null,
    )

    val cards: List<Card> get() = places.map { (code, name) -> kept.firstOrNull { it?.code == code }?.card ?: Card(name) }

    /** Watch faces, widgets and alerts only have the weather of the first city. */
    val first: Card? get() = cards.firstOrNull()

    private class Kept(val code: String, @Volatile var card: Card)

    private val kept = CopyOnWriteArrayList<Kept?>(arrayOfNulls(10))

    /** As it does once connected and every 15 minutes from then on. */
    fun askForWeather() = places.ifEmpty { listOf("" to "") }.forEach { (code, name) -> asks(code, name) }

    /** What [command] does to it, or null for one that isn't about its weather. It says yes to a change whatever came of it. */
    internal fun take(command: String, r: Message): (() -> Unit)? {
        val body = r.message(12)
        return when (command) {
            "10/6" -> { { reorder(places(body?.message(4))) } }
            "10/7" -> { { places(body, field = 5).forEach(::add) } }
            "10/8" -> { { remove(places(body?.message(4)).map { it.first }) } }
            "10/10" -> { { body!!.message(6)?.int(1)?.let { fahrenheit = it == 2 } } }
            else -> null
        }
    }

    /** The weather itself. It says nothing back. False for a [command] that is something else. */
    internal fun hears(command: String, r: Message): Boolean {
        val body = r.message(12)
        when (command) {
            "10/0" -> body?.message(1)?.let { now ->
                file(now.message(1)!!) { it.copy(degrees = signed(now.message(3)!!.int(2)), air = signed(now.message(7)!!.int(2))) }
                if (now.message(1)!!.text(4) == places.firstOrNull()?.first) now.float(9)?.let { seaPressure = it }
            }
            "10/1" -> body?.message(2)?.let { days -> file(days.message(1)!!) { it.copy(highs = days.message(2)!!.all(1).map { day -> signed(Message(day).message(3)!!.int(1)) }) } }
            "10/2" -> body?.message(2)?.let { hours -> file(hours.message(1)!!) { it.copy(hours = hours.message(2)!!.all(1).map { hour -> signed(Message(hour).message(3)!!.int(2)) }) } }
            else -> return false
        }
        return true
    }

    internal fun listPlaces(): Fields = Fields().message(4, Fields().apply { places.forEach { (code, name) -> message(1, Fields().text(1, code).text(2, name)) } })

    private fun reorder(asked: List<Pair<String, String>>) {
        if (onlyReorders) places.sortBy { p -> asked.indexOfFirst { it.first == p.first }.takeIf { it >= 0 } ?: asked.size } else if (asked.size <= room) set(asked)
    }

    private fun add(place: Pair<String, String>) {
        if (places.size < room && places.none { it.first == place.first }) places += place
    }

    /** The list gets shorter by as many as it was asked to remove, whether it had them or not, and a city without a name counts as a gap. */
    private fun remove(asked: List<String>) {
        val left = places.size - asked.size
        if (left < 0) return
        val named = places.filter { it.first !in asked && it.second.isNotEmpty() }
        set(List(left) { named.getOrElse(it) { "" to "" } })
    }

    private fun set(list: List<Pair<String, String>>) {
        places.clear()
        places += list
    }

    private fun places(list: Message?, field: Int = 1) = list?.all(field).orEmpty().map(::Message).map { it.text(1).orEmpty() to it.text(2).orEmpty() }

    /** A city's weather stays where it first went, with the name it first had. A new one goes to the first place that no city on the list is using. */
    private fun file(meta: Message, change: (Card) -> Card) {
        val code = meta.text(4) ?: return
        val own = kept.firstOrNull { it?.code == code } ?: Kept(code, Card(meta.text(3)!!)).also { new ->
            val free = kept.indexOfFirst { old -> places.none { it.first == old?.code } }
            if (free < 0) return
            kept[free] = new
        }
        own.card = change(own.card).copy(isHere = meta.int(5) == 1, at = meta.text(1))
    }

    private fun signed(raw: Int?): Int = (raw ?: 0).let { (it ushr 1) xor -(it and 1) }
}
