package club.touchtech.openmemeband.data

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What the simulated band shows that only the phone knows, and that nobody can ask it for: the events of the calendar, the
 * favourite contacts, the language, the profile with its goals, and the weather of the places on its list. It [asks] for the
 * weather of each by its code and name.
 */
class BandFromPhone(private val asks: (code: String, name: String) -> Unit) {
    data class Event(val title: String, val start: Long, val end: Long, val allDay: Boolean, val remindBefore: Int)

    /** Empty also once it was told to show none. */
    @Volatile var events = emptyList<Event>()
        private set

    /** Name and number, in the order of its list. */
    @Volatile var favourites = emptyList<Pair<String, String>>()
        private set

    @Volatile var language: String? = null
        private set

    /** The steps it cheers at, out of the profile it was last sent. */
    @Volatile var stepGoal: Int? = null
        private set

    /** What it was told of its wearer, in kg and cm. */
    @Volatile var weight: Float? = null
        private set
    @Volatile var height: Int? = null
        private set

    /** Code and name of each place, in the order it shows them. At first, what another app left on it. */
    val places = CopyOnWriteArrayList(listOf("accu:3352053" to "Elsewhere", "omb:0000" to "Weather"))

    class Weather(val published: String, val place: String, val degrees: Int)

    private val now = ConcurrentHashMap<String, Weather>()

    /** The highest of each day from "today" on, by place. */
    private val days = ConcurrentHashMap<String, List<Int>>()
    @Volatile var fahrenheit = false
        private set

    /** What its weather page opens with. Null when it has a place and no weather for it, or no place. */
    val weather: Weather? get() = places.firstOrNull()?.let { now[it.first] }
    val highs: List<Int> get() = places.firstOrNull()?.let { days[it.first] }.orEmpty()

    internal fun askForWeather() = places.forEach { (code, name) -> asks(code, name) }

    /** Null when the request is none of these. */
    internal fun take(command: String, r: Message): (() -> Unit)? = when (command) {
        "12/1" -> { { events = calendar(r.message(14)!!.message(2)!!) } }
        "21/7" -> { { favourites = r.message(23)!!.message(4)!!.all(1).map(::Message).map { it.text(1).orEmpty() to it.text(2).orEmpty() } } }
        "2/6" -> { { language = r.message(4)!!.message(20)!!.text(1) } }
        "8/0" -> { { r.message(10)!!.message(1)!!.let { stepGoal = it.int(7); height = it.int(1); weight = it.float(2) } } }
        "10/0" -> { { r.message(12)!!.message(1)!!.let { w -> file(w.message(1)!!)?.let { (code, meta) -> now[code] = Weather(meta.text(1)!!, meta.text(3)!!, signed(w.message(3)!!.int(2))) } } } }
        "10/1" -> { { r.message(12)!!.message(2)!!.let { f -> file(f.message(1)!!)?.let { (code, _) -> days[code] = f.message(2)!!.all(1).map { signed(Message(it).message(3)!!.int(1)) } } } } }
        "10/2" -> { {} }
        "10/6" -> { { places(r.message(12)?.message(4)).let { first -> places.sortBy { p -> first.indexOfFirst { it.first == p.first }.takeIf { it >= 0 } ?: first.size } } } }
        "10/7" -> { { places(r.message(12)!!, field = 5).forEach { p -> if (places.none { it.first == p.first }) places += p } } }
        "10/8" -> { { places(r.message(12)?.message(4)).forEach { gone -> places.removeAll { it.first == gone.first }; now -= gone.first; days -= gone.first } } }
        "10/10" -> { { fahrenheit = r.message(12)!!.message(6)!!.int(1) == 2 } }
        else -> null
    }

    internal fun listPlaces(): Fields = Fields().message(4, Fields().apply { places.forEach { (code, name) -> message(1, Fields().text(1, code).text(2, name)) } })

    private fun calendar(list: Message): List<Event> = if (list.int(2) == 1) emptyList() else list.all(1).map(::Message).map {
        Event(it.text(1).orEmpty(), (it.int(4) ?: 0).toLong(), (it.int(5) ?: 0).toLong(), it.int(6) == 1, it.int(7) ?: 0)
    }

    private fun places(list: Message?, field: Int = 1) = list?.all(field).orEmpty().map(::Message).map { it.text(1).orEmpty() to it.text(2).orEmpty() }

    /** It keeps weather by the code of the place, and has nowhere to put that of a place it doesn't list. */
    private fun file(meta: Message): Pair<String, Message>? = meta.text(4)?.takeIf { code -> places.any { it.first == code } }?.let { it to meta }

    private fun signed(raw: Int?): Int = (raw ?: 0).let { (it ushr 1) xor -(it and 1) }
}
