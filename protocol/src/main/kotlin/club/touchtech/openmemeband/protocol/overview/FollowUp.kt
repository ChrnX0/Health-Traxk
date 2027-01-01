package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.Habits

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
     * [since] is when it was first said. [back] is that it is measured again and no longer stands out; else it still does. [number] or [standing] is what is
     * measured now, and [acted] that the person opened the suggestion.
     */
    public data class Told(
        val id: String, val area: HealthArea, val since: Long, val back: Boolean, val acted: Boolean,
        val number: NumberView? = null, val standing: Standing? = null,
    )

    public fun of(overview: Overview, said: List<DayNotes.Said>): List<Told> {
        val today = overview.today
        val now = DayNotes.candidates(overview).associateBy { it.id }
        return said.filter { today - it.day in 0..LOOK_DAYS }.groupBy { it.id }.mapNotNull { (id, days) ->
            val since = days.minOf { it.day }
            if (today - since < AFTER_DAYS || today - days.maxOf { it.day } > RECENT_DAYS) return@mapNotNull null
            val area = days.first().area
            val acted = days.any { it.acted }
            val still = now[id]?.reason
            if (still != null) {
                val number = (still as? Reason.Changed)?.let { find(overview, area, it.change.kind.key) }
                return@mapNotNull Told(id, area, since, back = false, acted, number, (still as? Reason.Limit)?.standing)
            }
            val parts = id.split(':')
            when (parts[0]) {
                // Measured, and alike: not "can't tell", and not a change that now goes the other way.
                "changed" -> find(overview, area, parts[1])?.takeIf { it.change?.answer == Habits.Answer.ALIKE }
                    ?.let { Told(id, area, since, back = true, acted, number = it) }
                "limit" -> overview.standings.firstOrNull { DayNotes.key(it) == parts[1] && it.decides && !it.asks && it.place != Place.UNKNOWN }
                    ?.let { Told(id, area, since, back = true, acted, standing = it) }
                else -> null
            }
        }.sortedWith(compareByDescending<Told> { it.back }.thenBy { it.since }.thenBy { it.id }).take(MOST)
    }

    private fun find(overview: Overview, area: HealthArea, key: String): NumberView? =
        overview.areas.firstOrNull { it.area == area }?.numbers?.firstOrNull { it.kind.key == key }
}
