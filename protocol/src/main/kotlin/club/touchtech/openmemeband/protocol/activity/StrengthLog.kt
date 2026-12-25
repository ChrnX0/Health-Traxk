package club.touchtech.openmemeband.protocol.activity

/** A strength session written down on the phone: exercises, sets, load and rest (idea 063). */
public object StrengthLog {
    /**
     * One set. [kg] null is body weight only, which is not the same as 0 kg; [at] is when it was logged (Unix s),
     * or our best guess when [estimated], for a set noted while the band's clock was wrong. A [warmUp] only gets the body ready for the others,
     * and is no part of what an exercise came to: see [Session.work].
     */
    public data class Entry(
        public val reps: Int,
        public val kg: Double?,
        public val at: Long,
        public val estimated: Boolean = false,
        public val warmUp: Boolean = false,
    ) : java.io.Serializable // so that the one being put right outlives the phone being turned

    public data class Exercise(public val name: String, public val sets: List<Entry>)

    public data class Session(
        public val id: String,
        public val start: Long,
        public val exercises: List<Exercise>,
        public val note: String = "",
    ) {
        /** When the last set was logged, or [start] with none yet. */
        public val end: Long get() = exercises.flatMap { it.sets }.maxOfOrNull { it.at }?.coerceAtLeast(start) ?: start
        public val setCount: Int get() = exercises.sumOf { it.sets.size }
        /** Some of its times are guesses, so it can't be matched with what was measured at the time. */
        public val estimated: Boolean get() = exercises.any { e -> e.sets.any { it.estimated } }

        /** This session without its warm-ups: what records, volume and the sets of a muscle are made of. An exercise with nothing else goes too. */
        public fun work(): Session = copy(exercises = exercises.map { e -> e.copy(sets = e.sets.filter { !it.warmUp }) }.filter { it.sets.isNotEmpty() })
    }

    /** Longer than this between two sets isn't rest any more. */
    public const val MAX_REST_S: Long = 15 * 60L

    /**
     * Seconds from the set before (of any exercise) to each set of [session], by the set's time. Between two
     * estimated sets the pause is real; between an estimated and a measured one it isn't known.
     */
    public fun rests(session: Session): Map<Long, Int> = session.exercises.flatMap { it.sets }.sortedBy { it.at }
        .zipWithNext().filter { (a, b) -> a.estimated == b.estimated }
        .mapNotNull { (a, b) -> (b.at - a.at).takeIf { it in 1..MAX_REST_S }?.let { b.at to it.toInt() } }.toMap()

    /** [session] beginning at [start], with its estimated sets (or [all] of them) [by] seconds later. */
    public fun shift(session: Session, start: Long, by: Long, all: Boolean): Session = session.copy(
        id = start.toString(),
        start = start,
        exercises = session.exercises.map { e -> e.copy(sets = e.sets.map { if (all || it.estimated) it.copy(at = it.at + by, estimated = true) else it }) },
    )

    /** Reps times load over the sets that have a load and aren't warm-ups, or null when none is. */
    public fun volumeKg(sets: List<Entry>): Double? {
        val loaded = sets.filter { !it.warmUp }.mapNotNull { s -> s.kg?.let { it * s.reps } }
        return if (loaded.isEmpty()) null else loaded.sum()
    }

    /** The last time [exercise] was done before [before], and not only warmed up for unless it never was more. Names are compared without case or outer spaces. */
    public fun previous(sessions: List<Session>, exercise: String, before: Long): Exercise? {
        val times = sessions.filter { it.start < before }.sortedByDescending { it.start }
            .mapNotNull { s -> s.exercises.firstOrNull { it.sets.isNotEmpty() && same(it.name, exercise) } }
        return times.firstOrNull { e -> e.sets.any { !it.warmUp } } ?: times.firstOrNull()
    }

    /**
     * What the next set of [exercise] in [session] starts from: the same set of the last time, for as long as the loads have been those of then, or else the
     * last one done here. Null when there is neither. Warm-ups are gone through apart from the others, so that a change in one kind doesn't touch the other.
     * It is one for as many as the last time began with, until something else is done; [warmUp] is what the person says instead.
     */
    public fun next(sessions: List<Session>, session: Session, exercise: String, warmUp: Boolean? = null): Entry? {
        val done = session.exercises.firstOrNull { same(it.name, exercise) }?.sets.orEmpty().sortedBy { it.at }
        val last = previous(sessions, exercise, session.start)?.sets.orEmpty().sortedBy { it.at }
        val warm = warmUp ?: (done.all { it.warmUp } && done.size < last.takeWhile { it.warmUp }.size)
        val here = done.filter { it.warmUp == warm }
        val then = last.filter { it.warmUp == warm }
        val same = then.getOrNull(here.size)?.takeIf { here.indices.all { here[it].kg == then[it].kg } }
        return (same ?: here.lastOrNull() ?: done.lastOrNull())?.copy(warmUp = warm)
    }

    /** Adds [set] to [exercise], creating it when the session doesn't have it yet. */
    public fun add(session: Session, exercise: String, set: Entry): Session {
        val name = exercise.trim()
        // The time is what tells one set from another, so two written down in the same second can't share it.
        val taken = session.exercises.flatMap { it.sets }.map { it.at }.toSet()
        val set = set.copy(at = generateSequence(set.at) { it + 1 }.first { it !in taken })
        val i = session.exercises.indexOfFirst { same(it.name, name) }
        val exercises = if (i < 0) {
            session.exercises + Exercise(name, listOf(set))
        } else {
            session.exercises.mapIndexed { n, e -> if (n == i) e.copy(sets = e.sets + set) else e }
        }
        return session.copy(exercises = exercises)
    }

    /** Takes out [set] of [exercise], one alone even when two are alike; an exercise left with none goes too. The same session when it isn't there. */
    public fun remove(session: Session, exercise: String, set: Entry): Session = session.copy(
        exercises = session.exercises.mapNotNull { e -> if (e.name != exercise) e else e.copy(sets = e.sets - set).takeIf { it.sets.isNotEmpty() } },
    )

    /** Puts [new] in the place of [old], one alone even when two are alike. The same session when [old] isn't there. */
    public fun replace(session: Session, exercise: String, old: Entry, new: Entry): Session = session.copy(
        exercises = session.exercises.map { e ->
            val i = if (e.name == exercise) e.sets.indexOf(old) else -1
            if (i < 0) e else e.copy(sets = e.sets.mapIndexed { n, set -> if (n == i) new else set })
        },
    )

    /** Takes out the set logged at [at], wherever it is; the same session when there's none. */
    public fun removeAt(session: Session, at: Long): Session = session.copy(
        exercises = session.exercises.mapNotNull { e -> if (e.sets.none { it.at == at }) e else e.copy(sets = e.sets.filter { it.at != at }).takeIf { it.sets.isNotEmpty() } },
    )

    /** The exercises done last, newest first, each with only its latest set: what to start from next time. A warm-up is that only for one that has nothing else. */
    public fun recent(sessions: List<Session>, max: Int): List<Exercise> = sessions.flatMap { it.exercises }
        .filter { it.sets.isNotEmpty() && it.name.isNotBlank() }
        .sortedByDescending { e -> e.sets.maxOf { it.at } }
        .groupBy { key(it.name) }.values.take(max)
        .map { times ->
            val sets = times.flatMap { it.sets }
            Exercise(times.first().name.trim(), listOf(sets.filter { !it.warmUp }.ifEmpty { sets }.maxBy { it.at }))
        }

    /** "12,5" or "12.5" as kilograms; null for an empty or impossible load. */
    public fun parseKg(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 && it <= 1000 }

    /** What tells one exercise from another: two names are the same whatever their case and outer spaces. */
    public fun key(name: String): String = name.trim().lowercase()

    private fun same(a: String, b: String) = key(a) == key(b)
}
