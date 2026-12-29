package club.touchtech.openmemeband.protocol.activity

/** How long the rest after a set takes, as the person chose it, and what comes once it is over. */
public object RestTimes {
    /** The rests to choose from, in seconds. */
    public val OFFERED: List<Int> = listOf(60, 90, 120, 180)

    /**
     * The rest until one is chosen. With a minute or less muscles grow a little less, and past a minute and a half no difference was seen (Singer 2024,
     * doi:10.3389/fspor.2024.1429789). For strength one to two minutes seem to be enough for whoever begins (Grgic 2018, doi:10.1007/s40279-017-0788-x).
     */
    public const val USUAL_S: Int = 90

    /** The [seconds] of rest chosen after a set of [exercise]. After a [warmUp] the rest is another one. */
    public data class Choice(public val exercise: String, public val warmUp: Boolean, public val seconds: Int)

    /**
     * The seconds of rest after a set of [exercise], by the [choices] made so far, the last one at the end: its own, or else the last one chosen for another.
     * After a [warmUp] it is that of the other sets for as long as none was chosen after one.
     */
    public fun after(choices: List<Choice>, exercise: String, warmUp: Boolean): Int {
        val kind = choices.filter { it.warmUp == warmUp }
        val choice = kind.lastOrNull { StrengthLog.key(it.exercise) == StrengthLog.key(exercise) } ?: kind.lastOrNull()
        return choice?.seconds ?: if (warmUp) after(choices, exercise, warmUp = false) else USUAL_S
    }

    /** The [choices] once [seconds] was chosen after a set of [exercise]: each exercise has one, and another after its warm-ups. */
    public fun chosen(choices: List<Choice>, exercise: String, warmUp: Boolean, seconds: Int): List<Choice> =
        choices.filterNot { it.warmUp == warmUp && StrengthLog.key(it.exercise) == StrengthLog.key(exercise) } + Choice(exercise.trim(), warmUp, seconds)

    /** A [set], and the [exercise] it is of. */
    public data class ExerciseSet(public val exercise: String, public val set: StrengthLog.Entry)

    /** The set that the rest under way in [session] comes after: the last one written down, of whichever exercise. Null with none, or once it was over. */
    public fun last(session: StrengthLog.Session): ExerciseSet? =
        session.exercises.flatMap { e -> e.sets.map { ExerciseSet(e.name, it) } }.asReversed().maxByOrNull { it.set.at }?.takeIf { !session.closed }

    /**
     * What comes once the rest after the set logged at [at] is over, in the session that goes by [start]: the next set of the last time, or one more like
     * the last when there is nothing left of that. Null when nobody is resting after that set: another came since, or it was taken out.
     */
    public fun next(sessions: List<StrengthLog.Session>, start: Long, at: Long): ExerciseSet? {
        val session = sessions.firstOrNull { it.isOf(start) } ?: return null
        val last = last(session)?.takeIf { it.set.at == at } ?: return null
        val exercise = ExerciseNames.next(sessions, session) ?: last.exercise
        return StrengthLog.next(sessions, session, exercise)?.let { ExerciseSet(exercise, it) }
    }
}
