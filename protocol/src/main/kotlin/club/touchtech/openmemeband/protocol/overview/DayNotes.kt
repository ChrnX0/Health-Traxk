package club.touchtech.openmemeband.protocol.overview

/**
 * Which of the things that the [Overview] has to say are worth saying today, and which are better kept quiet. It works out no number of its own: it only chooses
 * among the reasons of the areas. What can't wait ([Urgent]) is not chosen here: it is always shown, whatever was said before.
 */
public object DayNotes {
    /** More than these in a day and none is read. */
    public const val MOST: Int = 3

    /** What was said comes back after this many days, if it still holds. */
    public const val AGAIN_DAYS: Int = 7

    /** What the person found of no help stays quiet for longer. */
    public const val NOT_HELPFUL_DAYS: Int = 30

    /** One thing to say. [id] is the same on another day for the same thing, and holds no value: what is measured, or what it is held against, and which way. */
    public data class Note(val id: String, val area: HealthArea, val reason: Reason, val was: Was? = null)

    /** Where a number that changed stood [before] it did, and the smallest difference from that worth a word: kept so that coming back can be told apart from staying. */
    public data class Was(val before: Double, val noticeable: Double)

    /** That [id], of the [area], was said on [day] and, if the person answered, whether it helped. */
    /** [acted] is whether the person opened the suggestion offered under it. */
    public data class Said(val id: String, val area: HealthArea, val day: Long, val helpful: Boolean? = null, val acted: Boolean = false, val was: Was? = null)

    public enum class Why { SAID_BEFORE, NOT_HELPFUL, OTHERS_FIRST }

    /** A thing left unsaid today. [day] is when it was last said, where that is why. */
    public data class Quiet(val note: Note, val why: Why, val day: Long? = null)

    public data class Page(val told: List<Note>, val quiet: List<Quiet>)

    /** Everything that could be said, the most pressing first: what is surely short of what is recommended, then what changed, the furthest first. */
    public fun candidates(overview: Overview): List<Note> {
        val short = overview.standings.filter { it.asks }.map { Note("limit:${key(it)}", it.area, Reason.Limit(it)) }
        val changed = overview.areas.flatMap { view -> view.reasons.filterIsInstance<Reason.Changed>().map { view.area to it } }
            .sortedByDescending { it.second.change.weight }
            .map { (area, reason) -> Note("changed:${reason.change.kind.key}:${if (reason.change.by.value > 0) "up" else "down"}", area, reason, was(overview, area, reason.change)) }
        return short + changed
    }

    /** Only where the change is the difference between two averages of the days: nights compared by their length and weighings aren't. */
    private fun was(overview: Overview, area: HealthArea, change: Change): Was? {
        if (change.forLength || change.kind.compared == NumberKind.Compared.OWN) return null
        val number = overview.areas.firstOrNull { it.area == area }?.numbers?.firstOrNull { it.kind.key == change.kind.key }
        return number?.average?.let { Was(it.value - change.by.value, change.noticeable) }
    }

    public fun pick(overview: Overview, said: List<Said>): Page {
        val all = candidates(overview)
        val today = overview.today
        // What was said today stays on the page all day, and takes its place before anything that comes in later.
        // It counts even where it no longer holds: a sync or a correction takes a note away, and doesn't make room for a fourth.
        val spent = said.filter { it.day == today }
        val saidToday = spent.mapTo(HashSet()) { it.id }
        val told = all.filter { it.id in saidToday }.toMutableList()
        var count = saidToday.size
        val areas = spent.mapTo(HashSet()) { it.area }
        val quiet = mutableListOf<Quiet>()
        for (note in all) {
            if (note.id in saidToday) continue
            val before = said.filter { it.id == note.id && it.day < today }
            val refused = before.filter { it.helpful == false && today - it.day < NOT_HELPFUL_DAYS }.maxOfOrNull { it.day }
            val last = before.maxOfOrNull { it.day }
            when {
                refused != null -> quiet += Quiet(note, Why.NOT_HELPFUL, refused)
                last != null && today - last < AGAIN_DAYS -> quiet += Quiet(note, Why.SAID_BEFORE, last)
                // One of each part: the stages of the sleep move together, and three of them would be one thing said three times.
                count >= MOST || note.area in areas -> quiet += Quiet(note, Why.OTHERS_FIRST)
                else -> {
                    told += note
                    count++
                    areas += note.area
                }
            }
        }
        return Page(told, quiet)
    }

    internal fun key(standing: Standing): String = when (standing) {
        is Standing.Sleep -> "sleep"
        is Standing.Activity -> "activity"
        is Standing.Strength -> "strength"
        is Standing.Pressure -> "pressure"
        is Standing.Cpap -> "cpap"
        is Standing.RestingHr -> "resting_hr"
        is Standing.Oxygen -> "oxygen"
    }
}
