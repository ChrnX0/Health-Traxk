package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.DayLinks
import club.touchtech.openmemeband.protocol.discovery.Habits

/**
 * The pairs of numbers from different parts of the health that this app looks at together, and why only these: each has a plain way in which the one could
 * bear on the other. All pairs of all numbers would be thousands, and some of them would stand out by luck alone.
 *
 * What the habits of the nights already answer (steps, stress, workouts and late bedtimes before a night) isn't asked again, so that nothing has two verdicts.
 */
public object HealthLinks {
    /** The [effect] number [after] so many days from the [cause] number. */
    public data class Wanted(val cause: String, val effect: String, val after: Int)

    public val ALL: List<Wanted> = listOf(
        // A night and the day that it opens.
        Wanted("sleep", "stress", 0),
        Wanted("sleep", "steps", 0),
        Wanted("sleep", "active", 0),
        Wanted("sleep", "mood", 0),
        Wanted("sleep", "heart_rate", 0),
        // A day and itself.
        Wanted("active", "mood", 0),
        Wanted("active", "stress", 0),
        // A day and the night that ends the next morning. The light before sleep already belongs to that night.
        Wanted("bright_light", "sleep", 1),
        Wanted("bright_light", "until_asleep", 1),
        Wanted("bright_light", "bedtime", 1),
        Wanted("evening_light", "sleep", 0),
        Wanted("evening_light", "until_asleep", 0),
        Wanted("mood", "sleep", 1),
    )

    /** What goes along with what in [known], by the days up to [today]. Of a number that several tell, the one is taken that the overview goes by. */
    public fun of(known: List<Known>, today: Long, unusual: Set<Long> = emptySet(), calendar: WorkCalendar? = null): List<DayLinks.Link> {
        val byKey = known.groupBy { it.kind.key }
        val numbers = byKey.mapValues { (key, of) ->
            val lead = Overview.lead(of, today)!!
            val kind = lead.kind
            DayLinks.Number(
                key,
                // Today's steps aren't all there yet.
                lead.days.filter { it.day < today || !kind.wholeDay },
                kind.noticeable, kind.carry,
                Habits.Measure.entries.firstOrNull { HealthNumbers.of(it) == kind },
            )
        }
        val pairs = ALL.mapNotNull { (cause, effect, after) ->
            DayLinks.Pair(numbers[cause] ?: return@mapNotNull null, numbers[effect] ?: return@mapNotNull null, after)
        }
        return DayLinks.of(pairs, today, unusual, calendar)
    }
}
