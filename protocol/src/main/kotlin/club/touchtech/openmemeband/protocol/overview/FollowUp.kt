package club.touchtech.openmemeband.protocol.overview

/**
 * What became of what the notes said some weeks ago, by what is measured now. It says how the number is, never that a suggestion did it. Where what is
 * known now can't tell, nothing is said: a number that stopped being measured hasn't got better.
 */
public object FollowUp {
    /** Before this the four weeks of now are mostly the same days as the four of then. */
    public const val AFTER_DAYS: Int = 14

    /** A thing last said longer ago than this is old news, and one first said longer ago than [LOOK_DAYS] is counted from then on. */
    public const val RECENT_DAYS: Int = 35
    public const val LOOK_DAYS: Int = 60

    public const val MOST: Int = 3

    /**
     * [since] is when it was first said. [back] is that it is where it was before, or no longer short of the recommendation; else it still is away. [number]
     * or [standing] is what is measured now, [was] where the number stood before it changed, and [acted] that the person opened the suggestion.
     */
    public data class Told(
        val id: String, val area: HealthArea, val since: Long, val back: Boolean, val acted: Boolean,
        val number: NumberView? = null, val standing: Standing? = null, val was: Double? = null,
    )

    public fun of(overview: Overview, said: List<DayNotes.Said>): List<Told> {
        val today = overview.today
        return said.filter { today - it.day in 0..LOOK_DAYS }.groupBy { it.id }.mapNotNull { (id, days) ->
            val since = days.minOf { it.day }
            if (today - since < AFTER_DAYS || today - days.maxOf { it.day } > RECENT_DAYS) return@mapNotNull null
            val area = days.first().area
            val acted = days.any { it.acted }
            val parts = id.split(':')
            when (parts[0]) {
                // Against where it was before the change, not against the four weeks before these: a number that stayed low stops changing.
                "changed" -> {
                    val was = days.filter { it.was != null }.minByOrNull { it.day }?.was ?: return@mapNotNull null
                    val number = find(overview, area, parts[1])?.takeIf { it.known >= HealthLimits.MIN_DAYS } ?: return@mapNotNull null
                    val now = number.average?.value ?: return@mapNotNull null
                    val away = (now - was.before) * (if (parts[2] == "up") 1 else -1)
                    // Gone past where it was, to the other side, is another thing, which the notes tell on their own.
                    if (away <= -was.noticeable) return@mapNotNull null
                    Told(id, area, since, back = away < was.noticeable, acted, number = number, was = was.before)
                }
                "limit" -> overview.standings.firstOrNull { DayNotes.key(it) == parts[1] && it.decides && it.place != Place.UNKNOWN }
                    ?.let { Told(id, area, since, back = !it.asks, acted, standing = it) }
                else -> null
            }
        }.sortedWith(compareByDescending<Told> { it.back }.thenBy { it.since }.thenBy { it.id }).take(MOST)
    }

    private fun find(overview: Overview, area: HealthArea, key: String): NumberView? =
        overview.areas.firstOrNull { it.area == area }?.numbers?.firstOrNull { it.kind.key == key }
}
