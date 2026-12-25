package club.touchtech.openmemeband.protocol.activity

/** What the wrist app needs to go through a strength session by itself, with the phone in a locker: what comes next, from which load, and the rest after each set. */
public object StrengthPlan {
    /** A session left without a new set for this long is over. The wrist app goes by the same time (`SESSION_MS` in its logic.js). */
    public const val OVER_S: Long = 2 * 3600L

    /** As many as this fit in a few messages, and in a list that still can be gone through on the wrist. */
    private const val EXERCISES = 30
    private const val SETS = 20
    private const val WARM_UPS = 5

    /**
     * The last time that [name] was done: its [sets] that count, and the [warmUps] that it began with. [rest] is the time to rest after one of its sets, in
     * seconds, and [warmRest] after one of its warm-ups.
     */
    public data class Exercise(
        public val name: String,
        public val sets: List<StrengthLog.Entry>,
        public val warmUps: List<StrengthLog.Entry>,
        public val rest: Int,
        public val warmRest: Int,
    )

    /** So many [sets] in a row of the [exercise] with this place in the plan's list. */
    public data class Run(public val exercise: Int, public val sets: Int)

    /** The [routines] come in their turn, the one of the next session first. [rest] and [warmRest] are for an exercise that isn't among the [exercises]. */
    public data class Plan(public val exercises: List<Exercise>, public val routines: List<List<Run>>, public val rest: Int, public val warmRest: Int)

    /**
     * The plan for the session that comes after those of [sessions] that are over at [now], with the rests as chosen in [choices]. One under way isn't in it:
     * the wrist knows what it did itself, and the plan doesn't change with every set.
     */
    public fun of(sessions: List<StrengthLog.Session>, choices: List<RestTimes.Choice>, now: Long): Plan {
        val past = sessions.filter { now - it.end >= OVER_S }
        val turns = ExerciseNames.turns(past)
        val names = turns.flatten() + ExerciseNames.own(past, StrengthLog.Session(id = "", start = now, exercises = emptyList()))
        val exercises = names.distinctBy(StrengthLog::key).mapNotNull { name ->
            val sets = StrengthLog.previous(past, name, now)?.sets?.sortedBy { it.at } ?: return@mapNotNull null
            Exercise(
                name = name,
                sets = sets.filter { !it.warmUp }.take(SETS),
                warmUps = sets.takeWhile { it.warmUp }.take(WARM_UPS),
                rest = RestTimes.after(choices, name, warmUp = false),
                warmRest = RestTimes.after(choices, name, warmUp = true),
            )
        }.take(EXERCISES)
        val places = exercises.withIndex().associate { (i, e) -> StrengthLog.key(e.name) to i }
        val routines = turns.map { turn -> runs(turn.mapNotNull { places[StrengthLog.key(it)] }) }.filter { it.isNotEmpty() }
        return Plan(exercises, routines, RestTimes.after(choices, "", warmUp = false), RestTimes.after(choices, "", warmUp = true))
    }

    private fun runs(sets: List<Int>): List<Run> = sets.fold(emptyList()) { runs, exercise ->
        val last = runs.lastOrNull()
        if (last?.exercise == exercise) runs.dropLast(1) + last.copy(sets = last.sets + 1) else runs + Run(exercise, 1)
    }
}
