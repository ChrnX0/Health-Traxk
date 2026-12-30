package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.CARRY
import java.time.LocalDate

/**
 * What goes along with what, between one part of somebody's health and another: after days with much of the one (the highest third of their kind of day around
 * them), was the other higher or lower than after days with little of it (the lowest third)? The middle third is left out ([Habits.thirds]).
 *
 * It asks what [TwoGroups] asks of every difference before it tells one. The days held against each other are of the same kind, work or off, both of the one
 * and of the other, measured by the same sources, and at most [Habits.REACH_DAYS] apart. All the pairs are judged together, the pairs of one cause as a group.
 *
 * It tells that two things went together, not that one brought the other.
 */
public object DayLinks {
    /** How far back it looks. */
    public const val DAYS: Int = 365

    /** One number by the day it belongs to; one of a night belongs to the day it ended on. */
    public data class Number(
        val key: String,
        val days: List<Reading>,
        /** The smallest difference worth a word. Null where nobody knows it: then it goes by how far the days lie apart. */
        val noticeable: Noticeable? = null,
        /** How much of what sets a day apart the next one usually still has. */
        val carry: Double = CARRY,
        /** What of a night it is, where it is one: it is then compared on the same scale as everywhere else. */
        val measure: Habits.Measure? = null,
    )

    /** Whether the [effect] went with the [cause] of [after] days before it: 0 for the same day, 1 for the night that ends the next morning. */
    public data class Pair(val cause: Number, val effect: Number, val after: Int)

    /** [with] is the middle of the effect after much of the cause, [without] what the same days would be after little of it, and [by] the first less the second. */
    public data class Link(
        val cause: String,
        val effect: String,
        val after: Int,
        val answer: Habits.Answer,
        val with: Double,
        val without: Double,
        val by: Estimate,
    )

    /** One link for each of the [pairs] that has enough days of both kinds, in their order. The [unusual] days count nowhere. */
    public fun of(pairs: List<Pair>, today: Long, unusual: Set<Long> = emptySet(), calendar: WorkCalendar? = null): List<Link> {
        fun off(day: Long) = calendar?.works(LocalDate.ofEpochDay(day)) == false
        val window = today - DAYS + 1..today
        // Which days had much of each cause and which little: the same for all its pairs.
        val much = pairs.map { it.cause }.distinctBy { it.key }.associate { cause ->
            val amounts = cause.days.filter { it.day in window && it.value.isFinite() }.map { Habits.Amount(it.day, off(it.day), it.value) }
            cause.key to Habits.thirds(amounts, unusual)
        }
        val compared = pairs.mapNotNull { pair ->
            val (cause, effect, after) = pair
            val sources = cause.days.associate { it.day to it.source }
            val sides = much.getValue(cause.key)
            val noticeable = effect.measure?.noticeable ?: effect.noticeable
            val scale = effect.measure?.scale?.takeUnless { it.byLength } ?: run {
                val values = effect.days.filter { it.day in window }.map { it.value }
                val known = noticeable ?: DayNumbers.worth(values) ?: return@mapNotNull null
                val least = DayNumbers.least(known, values) ?: return@mapNotNull null
                Scale(least / 2, known, effect.carry)
            }
            fun points(high: Boolean) = effect.days.mapNotNull { day ->
                val before = day.day - after
                if (day.day !in window || day.day in unusual || before in unusual || sides[before] != high) return@mapNotNull null
                val value = scale.scaled(day.value).takeIf { it.isFinite() } ?: return@mapNotNull null
                // Days are held only against days with the same word for who measured: it says who measured both, and what kind of day the cause had.
                TwoGroups.Point(day.day, off(day.day), "${sources[before]} ${day.source} ${off(before)}", value)
            }.sortedBy { it.day }
            TwoGroups.compare(scale, points(true), points(false), Habits.MIN_NIGHTS, Habits.MIN_WITHOUT, Habits.REACH_DAYS)?.let { pair to it }
        }
        val causes = compared.map { (pair, _) -> pair.cause.key }.distinct()
        val limits = causes.zip(TwoGroups.limits(causes.map { cause -> compared.filter { (pair, _) -> pair.cause.key == cause }.map { (_, by) -> by.byLuck } })).toMap()
        return compared.map { (pair, by) ->
            by.told(limits.getValue(pair.cause.key)).let { Link(pair.cause.key, pair.effect.key, pair.after, it.answer, it.with, it.without, it.by) }
        }
    }
}
