package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/** A strength session written down on the phone: exercises, sets, load and rest (idea 063). */
public object StrengthLog {
    /**
     * One set. [kg] null is body weight only, which is not the same as 0 kg; [at] is when it was logged (Unix s),
     * or our best guess when [estimated], for a set noted while the band's clock was wrong. A [warmUp] only gets the body ready for the others,
     * and is no part of what an exercise came to: see [Session.work]. One that came from the [wrist] goes by the clock there.
     */
    public data class Entry(
        public val reps: Int,
        public val kg: Double?,
        public val at: Long,
        public val estimated: Boolean = false,
        public val warmUp: Boolean = false,
        public val wrist: Boolean = false,
    ) : java.io.Serializable // so that the one being put right outlives the phone being turned

    public data class Exercise(public val name: String, public val sets: List<Entry>)

    /**
     * One workout, wherever its sets were noted. [starts] are the others that it goes by: that of the wrist, which says it with every set, and that of a page
     * of the phone that was opened before it was known to be of this one.
     */
    public data class Session(
        public val id: String,
        public val start: Long,
        public val exercises: List<Exercise>,
        public val note: String = "",
        public val starts: List<Long> = emptyList(),
    ) {
        /** When the last set was logged, or [start] with none yet. */
        public val end: Long get() = exercises.flatMap { it.sets }.maxOfOrNull { it.at }?.coerceAtLeast(start) ?: start
        public val setCount: Int get() = exercises.sumOf { it.sets.size }
        /** Some of its times are guesses, so it can't be matched with what was measured at the time. */
        public val estimated: Boolean get() = exercises.any { e -> e.sets.any { it.estimated } }

        /** Whether this is the one that somebody knows to have begun at [start]. */
        public fun isOf(start: Long): Boolean = start == this.start || start in starts

        /** This session without its warm-ups: what records, volume and the sets of a muscle are made of. An exercise with nothing else goes too. */
        public fun work(): Session = copy(exercises = exercises.map { e -> e.copy(sets = e.sets.filter { !it.warmUp }) }.filter { it.sets.isNotEmpty() })
    }

    /** Longer than this between two sets isn't rest any more. */
    public const val MAX_REST_S: Long = 15 * 60L

    /** A session left without a new set for this long is over. The wrist app goes by the same time (`SESSION_MS` in its logic.js). */
    public const val OVER_S: Long = 2 * 3600L

    /** The session that is going on at [now], the one with the latest set. Null when they are all over. */
    public fun underWay(sessions: List<Session>, now: Long): Session? = sessions.filter { abs(now - it.end) < OVER_S }.maxByOrNull { it.end }

    /**
     * The session that a set done at [at] goes into, noted on the wrist in the workout that began there at [start]: the one that goes by it, or else the nearest
     * one of the phone that wasn't over by then, or a new one. Whoever ended a workout on the wrist and began another there meant it, so one that has
     * a set of the wrist is never the other's. Nor is an [estimated] set put into one of the phone: with a guess in it, a session can't be matched with
     * what was measured at the time any more.
     */
    public fun ofWrist(sessions: List<Session>, start: Long, at: Long, estimated: Boolean = false): Session {
        sessions.firstOrNull { it.isOf(start) }?.let { return it }
        val known = if (estimated) emptyList() else sessions.filter { s -> s.exercises.none { e -> e.sets.any { it.wrist || it.estimated } } }
        val near = known.filter { it.apart(at, at) < OVER_S }.minByOrNull { it.apart(at, at) }
        return when {
            near == null -> Session(start.toString(), start, emptyList())
            start < near.start -> near.copy(id = start.toString(), start = start, starts = near.starts + near.start)
            else -> near.copy(starts = near.starts + start)
        }
    }

    /**
     * The session of a page that was opened at [start]: the one that began with it, or else the one going on at [now], which the wrist may have begun since.
     * With [alone] a new one was asked for while that one was going on. Null when there is none yet.
     */
    public fun ofPage(sessions: List<Session>, start: Long, now: Long, alone: Boolean = false): Session? =
        sessions.firstOrNull { it.isOf(start) } ?: if (alone) null else underWay(sessions, now)

    /** The session that a set done at [at] goes into, noted on such a page. A new one begins with the page, unless that was opened long before the first set. */
    public fun ofPhone(sessions: List<Session>, start: Long, at: Long, alone: Boolean = false): Session {
        val session = ofPage(sessions, start, at, alone)
        return when {
            session == null -> if (at - start <= MAX_REST_S) Session(start.toString(), start, emptyList()) else Session(at.toString(), at, emptyList(), starts = listOf(start))
            session.isOf(start) -> session
            else -> session.copy(starts = session.starts + start)
        }
    }

    /** The one of the [sessions] nearest to [session], when so little is between them that both may be one workout. */
    public fun beside(sessions: List<Session>, session: Session): Session? =
        sessions.filter { it.id != session.id && it.apart(session.start, session.end) < OVER_S }.minByOrNull { it.apart(session.start, session.end) }

    /** The two sessions as one: every set of both by its time, and both notes. It begins with the first of them, and goes by all that either went by. */
    public fun join(one: Session, other: Session): Session {
        val (first, second) = listOf(one, other).sortedBy { it.start }
        val sets = second.exercises.flatMap { e -> e.sets.map { e.name to it } }.sortedBy { (_, set) -> set.at }
        return sets.fold(first) { session, (exercise, set) -> add(session, exercise, set) }.copy(
            note = listOf(first.note, second.note).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n"),
            starts = (first.starts + second.start + second.starts).distinct(),
        )
    }

    /** Seconds between this session and what went on from [from] to [to]. */
    private fun Session.apart(from: Long, to: Long): Long = maxOf(from - end, start - to, 0)

    /** With the sets of each exercise by their time, and the exercises by their first one: what the wrist noted may come after what was done later. */
    private fun Session.inOrder(): Session =
        copy(exercises = exercises.map { e -> e.copy(sets = e.sets.sortedBy { it.at }) }.sortedBy { e -> e.sets.firstOrNull()?.at ?: Long.MAX_VALUE })

    /**
     * Seconds from the set before (of any exercise) to each set of [session], by the set's time. Between two
     * estimated sets the pause is real; between an estimated and a measured one it isn't known.
     */
    public fun rests(session: Session): Map<Long, Int> = session.exercises.flatMap { it.sets }.sortedBy { it.at }
        .zipWithNext().filter { (a, b) -> a.estimated == b.estimated }
        .mapNotNull { (a, b) -> (b.at - a.at).takeIf { it in 1..MAX_REST_S }?.let { b.at to it.toInt() } }.toMap()

    /**
     * [session] once the clock of the wrist is put right: the workout that it said to have begun at [from] did at [start]. Its estimated sets are [by] seconds
     * later, or [all] that the wrist noted in it. Those of the phone stay where they are, and no session begins after its first set.
     */
    public fun shift(session: Session, start: Long, by: Long, all: Boolean, from: Long = session.start): Session {
        val moved = session.copy(
            exercises = session.exercises.map { e ->
                e.copy(sets = e.sets.map { if (it.estimated || all && it.wrist && it.at >= from) it.copy(at = it.at + by, estimated = true) else it })
            },
        ).inOrder()
        val begins = minOf(if (session.start == from) start else session.start, moved.exercises.firstOrNull()?.sets?.firstOrNull()?.at ?: Long.MAX_VALUE)
        return moved.copy(id = begins.toString(), start = begins, starts = (session.starts + session.start + start).distinct() - begins)
    }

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

    /** Adds [set] to [exercise], in its place by the time, creating it when the session doesn't have it yet. */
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
        return session.copy(exercises = exercises).inOrder()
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

    /** The set that the wrist says it logged at [at]. Where another had that second by the time it got here, it stands at the next one that was free, as [add] does. */
    public fun ofWristAt(session: Session, at: Long): Entry? {
        val sets = session.exercises.flatMap { it.sets }.associateBy { it.at }
        return generateSequence(at) { it + 1 }.map { sets[it] }.takeWhile { it != null }.firstOrNull { it?.wrist == true }
    }

    /** Takes out the set that the wrist logged at [at], and none of the phone; the same session when it isn't there. */
    public fun removeAt(session: Session, at: Long): Session {
        val set = ofWristAt(session, at) ?: return session
        return session.exercises.filter { set in it.sets }.fold(session) { left, e -> remove(left, e.name, set) }
    }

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
