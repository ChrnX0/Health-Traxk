package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import kotlin.math.roundToInt

/** The best of each exercise written down in a [StrengthLog], and how it got there. */
public object StrengthRecords {
    /** Kilograms are counted in hundredths. Repetitions count only in sets with no load but the body's own. */
    public enum class Kind {
        LOAD,
        ONE_REP_MAX,
        SET_VOLUME,
        SESSION_VOLUME,
        SET_REPS,
        SESSION_REPS;

        /** [value] as the pages tell it. An estimate is told in whole kilograms, as it comes no closer than that. */
        internal fun told(value: Int): Int = if (this == ONE_REP_MAX) (value + 50) / 100 else value
    }

    /** The best [value] of a session, and the [set] that reached it when it took only one. */
    public data class Best(val value: Int, val set: Entry?)

    /** What was done of an exercise in the [session] that began then. */
    public data class Day(val session: Long, val sets: List<Entry>)

    /** [kg] lifted [reps] times in a row, for the first time in the [session] that began then. */
    public data class Lift(val reps: Int, val kg: Double, val session: Long)

    public data class Exercise(
        /** As it was written the last time. */
        val name: String,
        /** From the first to the last. */
        val days: List<Day>,
        val records: List<RecordProgress<Kind>>,
        /** The heaviest loads, from the fewest repetitions to the most: each was lifted more times than any that is heavier. */
        val lifts: List<Lift>,
    ) {
        /** Whether this is the exercise with that [name], whatever the case it is written in. */
        public fun isCalled(name: String): Boolean = StrengthLog.key(this.name) == StrengthLog.key(name)

        /** The records that the [session] which began then took. */
        public fun takenBy(session: Long): List<RecordTaken<Kind>> = records.mapNotNull { it.takenBy(session) }

        /** The set that holds the record of a [kind], if it took only one. */
        public fun holder(kind: Kind): Entry? = records.firstOrNull { it.kind == kind }?.let { r -> best(days.first { it.session == r.standing.start }.sets, kind)?.set }

        /** The records that sets of the [session] took by themselves from an earlier one, by when each set was written down. */
        public fun takenBySets(session: Long): Map<Long, List<Kind>> {
            val sets = days.firstOrNull { it.session == session }?.sets ?: return emptyMap()
            return takenBy(session).filter { it.before != null }.mapNotNull { r -> best(sets, r.kind)?.set?.let { it.at to r.kind } }.groupBy({ it.first }, { it.second })
        }

        /** The records that [sets], some of the [session] or all of it, took from an earlier one. What a whole session adds up to is theirs only with none missing. */
        public fun takenWith(session: Long, sets: List<Entry>): List<Kind> {
            val all = days.firstOrNull { it.session == session }?.sets ?: return emptyList()
            return takenBy(session).filter { it.before != null }.map { it.kind }.filter { kind -> best(all, kind)?.set?.let(sets::contains) ?: sets.containsAll(all) }
        }
    }

    /** Each exercise of [sessions] with something to measure, from the one done last to the one done longest ago. Warm-ups are none of it. */
    public fun of(sessions: List<StrengthLog.Session>): List<Exercise> = sessions.map { it.work() }.sortedBy { it.start }
        .flatMap { s -> s.exercises.filter { it.name.isNotBlank() && it.sets.isNotEmpty() }.map { s.start to it } }
        .groupBy { (_, e) -> StrengthLog.key(e.name) }.values
        .map { each ->
            val days = each.groupBy({ it.first }, { it.second.sets }).map { (session, sets) -> Day(session, sets.flatten()) }
            val records = Kind.entries.mapNotNull { kind ->
                RecordProgress.of(kind, days.mapNotNull { d -> best(d.sets, kind)?.let { RecordMark(it.value, d.session) } }, kind::told)
            }
            Exercise(each.last().second.name.trim(), days, records, lifts(days))
        }
        .filter { it.records.isNotEmpty() }
        .sortedByDescending { e -> e.days.last().sets.maxOf { it.at } }

    /** The best of [sets], and of two as good the first. Null when none of them has what [kind] is about. */
    public fun best(sets: List<Entry>, kind: Kind): Best? = when (kind) {
        Kind.SESSION_VOLUME -> StrengthLog.volumeKg(sets)?.let { Best(hundredths(it), null) }
        Kind.SESSION_REPS -> Best(sets.filter { it.kg == null }.sumOf { it.reps }, null)
        else -> sets.mapNotNull { s -> value(s, kind)?.let { Best(it, s) } }.maxByOrNull { it.value }
    }?.takeIf { kind.told(it.value) > 0 }

    private fun value(set: Entry, kind: Kind): Int? {
        val kg = set.kg ?: return set.reps.takeIf { kind == Kind.SET_REPS }
        return when (kind) {
            Kind.LOAD -> hundredths(kg)
            Kind.SET_VOLUME -> hundredths(kg * set.reps)
            Kind.ONE_REP_MAX -> oneRepMax(kg, set.reps)?.let(::hundredths)
            else -> null
        }
    }

    /**
     * The load that could be lifted once by someone who can lift [kg] just [reps] times, by Brzycki's equation: of six, the closest on the bench press
     * for up to ten repetitions. Null above that, where none of them comes near.
     */
    public fun oneRepMax(kg: Double, reps: Int): Double? = if (reps in 1..MOST_REPS) kg * 36 / (37 - reps) else null

    private fun lifts(days: List<Day>): List<Lift> {
        val best = mutableListOf<Lift>()
        days.flatMap { d -> d.sets.mapNotNull { s -> s.kg?.takeIf { it > 0 && s.reps > 0 }?.let { Lift(s.reps, it, d.session) } } }
            .sortedWith(compareByDescending<Lift> { it.reps }.thenByDescending { it.kg })
            .forEach { if (best.isEmpty() || it.kg > best.last().kg) best += it }
        return best.asReversed().toList()
    }

    private fun hundredths(kg: Double): Int = (kg * 100).roundToInt()

    public const val MOST_REPS: Int = 10
}
