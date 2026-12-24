package club.touchtech.openmemeband.data

/**
 * What the simulated band shows that only the phone knows, and that nobody can ask it for: the events of the calendar, the
 * favourite contacts, the language, and the profile with its goals. The weather is in [BandWeather].
 */
class BandFromPhone {
    data class Event(val title: String, val start: Long, val end: Long, val allDay: Boolean, val remindBefore: Int, val place: String)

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

    /** Null when the request is none of these. */
    internal fun take(command: String, r: Message): (() -> Unit)? = when (command) {
        "12/1" -> { { events = calendar(r.message(14)!!.message(2)!!) } }
        "21/7" -> { { favourites = r.message(23)!!.message(4)!!.all(1).map(::Message).map { it.text(1).orEmpty() to it.text(2).orEmpty() } } }
        "2/6" -> { { language = r.message(4)!!.message(20)!!.text(1) } }
        "8/0" -> { { r.message(10)!!.message(1)!!.let { stepGoal = it.int(7); height = it.int(1); weight = it.float(2) } } }
        else -> null
    }

    private fun calendar(list: Message): List<Event> = if (list.int(2) == 1) emptyList() else list.all(1).map(::Message).map {
        Event(it.text(1).orEmpty(), (it.int(4) ?: 0).toLong(), (it.int(5) ?: 0).toLong(), it.int(6) == 1, it.int(7) ?: 0, it.text(3).orEmpty())
    }
}
