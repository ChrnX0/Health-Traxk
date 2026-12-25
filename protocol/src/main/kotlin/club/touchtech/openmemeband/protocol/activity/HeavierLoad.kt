package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Kind

/**
 * When the load of an exercise can go up, by the repetitions that the person goes for in each set. The American College of Sports Medicine recommends
 * 2% to 10% more once one or two repetitions over the goal can be done (2009, doi:10.1249/MSS.0b013e3181915670). Which sets are looked at, that all of
 * them have to go past the goal, and for how long a time still counts, is the app's choice.
 */
public object HeavierLoad {
    /** The repetitions to choose from. */
    public val GOALS: List<Int> = listOf(3, 4, 5, 6, 8, 10, 12, 15, 20)

    /** After this long, what was done says nothing of what can be done now. */
    private const val RECENT_S = 56 * 86_400L

    /** The heaviest load of the last time, in the [session] that began then. Loads are in kilograms. */
    public data class Last(
        val session: Long,
        val kg: Double,
        /** Of each set with this load. */
        val reps: List<Int>,
        /** How many of those sets went past the goal. */
        val past: Int,
        /** The heaviest load above this one that the goal was reached with in the weeks before. */
        val heavier: Double?,
        /** This load and 2% more, to go up to at least. */
        val least: Double,
        /** This load and 10% more, to go up to at most. */
        val most: Double,
    ) {
        val canGoUp: Boolean get() = past == reps.size && heavier == null
    }

    /**
     * How the last time of [exercise] before [now] went, with [goal] repetitions to go for in each set. Null when that was more than eight weeks ago, when
     * it had no load, or one so light that no tenth of a kilogram lies between 2% and 10% more.
     */
    public fun last(exercise: StrengthRecords.Exercise, goal: Int, now: Long): Last? {
        val day = exercise.days.lastOrNull { it.session < now }?.takeIf { now - it.session <= RECENT_S } ?: return null
        val load = day.sets.mapNotNull(::load).maxOrNull() ?: return null
        // In tenths of a kilogram, up to the next one and down to the one before, for both to be inside.
        val least = (load * 102 + 999) / 1000
        val most = load * 110 / 1000
        if (least > most) return null
        val reps = day.sets.filter { load(it) == load }.map { it.reps }
        val heavier = exercise.days.filter { it.session < day.session && day.session - it.session <= RECENT_S }
            .flatMap { it.sets }.filter { it.reps >= goal }.mapNotNull(::load).filter { it > load }.maxOrNull()
        return Last(day.session, load / 100.0, reps, reps.count { it > goal }, heavier?.let { it / 100.0 }, least / 10.0, most / 10.0)
    }

    /** In hundredths of a kilogram; null without one. */
    private fun load(set: Entry): Int? = StrengthRecords.best(listOf(set), Kind.LOAD)?.value
}
