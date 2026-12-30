package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/** A strength session written down on the phone: exercises, sets, load and rest (idea 063). */
public object StrengthLog {
    /**
     * One set. [kg] null is body weight only, which is not the same as 0 kg; [at] is when it was logged (Unix s),
     * or our best guess when [estimated], for a set noted while the band's clock was wrong. A [warmUp] only gets the body ready for the others,
     * and is no part of what an exercise came to: see [Session.work]. One that came from the [wrist] goes by the clock there, and is known there by what
     * was [said] of it. Of one written down [later], once its session was over, nobody knows when it was done: [at] only keeps its place among the others.
     */
    public data class Entry(
        public val reps: Int,
        public val kg: Double?,
        public val at: Long,
        public val estimated: Boolean = false,
        public val warmUp: Boolean = false,
        public val wrist: Boolean = false,
        public val later: Boolean = false,
        public val said: Said? = null,
        /** When its last repetition ended, when the wrist counted it: the set is noted later, by the tap that closes it. */
        public val stopped: Long? = null,
    ) : java.io.Serializable { // so that the one being put right outlives the phone being turned
        /** From when the rest after it counts. */
        public val restFrom: Long get() = stopped ?: at

        /** Whether it was noted as it was done, by a clock that was right. Rests and the heart rate go by that. */
        public val timed: Boolean get() = !estimated && !later
    }

    /**
     * What the wrist said of a set by its own clock: the [start] of the workout, and when it was noted. The set goes by that there, whatever became of it here:
     * another one may have had its second, or that clock was put right. Those kept by an app before this one have none.
     */
    public data class Said(public val start: Long, public val at: Long) : java.io.Serializable

    public data class Exercise(public val name: String, public val sets: List<Entry>)

    /**
     * One workout, wherever its sets were noted. [starts] are the others that it goes by: that of the wrist, which says it with every set, and that of a page
     * of the phone that was opened before it was known to be of this one. [doneAt] is when the person said that they were done.
     */
    public data class Session(
        public val id: String,
        public val start: Long,
        public val exercises: List<Exercise>,
        public val note: String = "",
        public val starts: List<Long> = emptyList(),
        public val doneAt: Long? = null,
    ) {
        /** When the last set was logged, or [start] with none yet. */
        public val end: Long get() = exercises.flatMap { it.sets }.maxOfOrNull { it.at }?.coerceAtLeast(start) ?: start
        public val setCount: Int get() = exercises.sumOf { it.sets.size }
        /** Some of its times are guesses, so it can't be matched with what was measured at the time. */
        public val estimated: Boolean get() = exercises.any { e -> e.sets.any { it.estimated } }

        /** Whether the person said that they were done, and did no set since. One written down [later] has no time of its own, so it says nothing of that. */
        public val ended: Boolean get() = setCount > 0 && doneAt != null && exercises.all { e -> e.sets.all { it.later || it.at <= doneAt } }

        /** Whether it isn't going on, however little time went by: it was [ended], or its last set was written down once it was over, whichever time that stands at. */
        public val closed: Boolean get() = ended || exercises.flatMap { it.sets }.maxByOrNull { it.at }?.later == true

        /** Whether this is the one that somebody knows to have begun at [start]. */
        public fun isOf(start: Long): Boolean = start == this.start || start in starts

        /** This session without its warm-ups: what records, volume and the sets of a muscle are made of. An exercise with nothing else goes too. */
        public fun work(): Session = copy(exercises = exercises.map { e -> e.copy(sets = e.sets.filter { !it.warmUp }) }.filter { it.sets.isNotEmpty() })
    }

    /** Longer than this between two sets isn't rest any more. */
    public const val MAX_REST_S: Long = 15 * 60L

    /** A session left without a new set for this long is over. The wrist app goes by the same time (`SESSION_MS` in its logic.js). */
    public const val OVER_S: Long = 2 * 3600L

    /** The last set of a strength workout is often noted once that was ended, and is of it for so long after. */
    public const val AFTER_END_S: Long = 120

    /** Whoever did a workout longer ago than so many days is no more asked for its sets: by then they are forgotten. */
    public const val ASK_DAYS: Long = 14

    /** A workout that was recorded, from its [start] to its [end]. What is done in it may be [sets], as in a strength workout; those of a run nobody asks for. */
    public data class Recorded(public val start: Long, public val end: Long, public val sets: Boolean = true) {
        /** Until when a set that is noted is of it. Right after a run it is the first of what comes next. */
        public val until: Long get() = if (sets) end + AFTER_END_S else end

        /** Whether a set noted at [at] is of it. */
        public fun holds(at: Long): Boolean = at in start..until
    }

    /** The session that is going on at [now], the one with the latest set. Null when they are all over: whoever [ended][Session.ended] that one is in none before it. */
    public fun underWay(sessions: List<Session>, now: Long): Session? =
        sessions.filter { (it.ended || !it.closed) && abs(now - it.end) < OVER_S }.maxByOrNull { it.end }?.takeIf { !it.ended }

    /**
     * Whether what a page opened at [start] is about is over at [now], so that what is still written down there was done before that: its [session], or with
     * none yet the workout that [start] is in. It is when the person [ended][Session.ended] it, or the last set is from long ago, or was written down
     * [later][Entry.later] itself, or was done in one of the workouts [recorded] that has ended since. While somebody is [training] again, that the one before
     * ended says nothing. With no set yet it is when it stands in one of those workouts. Whoever said that they go on ([goesOn] is when) is believed: what had
     * ended by then says nothing any more.
     */
    public fun isOver(session: Session?, start: Long, now: Long, recorded: List<Recorded> = emptyList(), training: Boolean = false, goesOn: Long? = null): Boolean {
        val old = session != null && abs(now - session.end) >= OVER_S
        val since = recorded.filter { goesOn == null || it.end > goesOn }
        return when {
            session == null || session.setCount == 0 -> old || since.any { (session?.start ?: start) in it.start..it.end }
            old || session.ended || session.closed && (goesOn == null || session.end > goesOn) -> true
            training || session.estimated -> false
            else -> since.any { it.holds(session.end) && now > it.until }
        }
    }

    /**
     * Whether somebody may be training still in a [session] that [isOver] says is over, and so is asked: its last set is from less than two hours ago. Whoever
     * opened the page of one of the workouts [recorded], at its [start], to write its sets down isn't mistaken about that.
     */
    public fun mayGoOn(session: Session?, start: Long, now: Long, recorded: List<Recorded>): Boolean {
        val began = session?.start ?: start
        val noted = session != null && session.exercises.any { e -> e.sets.any { it.timed } }
        return abs(now - (session?.end ?: start)) < OVER_S && (noted || recorded.none { it.start == began })
    }

    /**
     * Those of the workouts [recorded] whose sets were never written down. One near to sets that are in none of them is left out, for they may be its own:
     * noted once it had ended, or with a guess for their time.
     */
    public fun unwritten(sessions: List<Session>, recorded: List<Recorded>): List<Recorded> {
        fun Session.isOf(workout: Recorded) = !estimated && exercises.any { e -> e.sets.any { workout.holds(it.at) } }
        val loose = sessions.filter { s -> s.setCount > 0 && recorded.none { s.isOf(it) } }
        return recorded.filter { w -> w.sets && sessions.none { it.isOf(w) } && loose.none { it.apart(w.start, w.end) < OVER_S } }
    }

    /** The session in which the sets of a [workout] that has none are written down, when it has one already: it may have been kept for its note alone. */
    public fun emptyIn(sessions: List<Session>, workout: Recorded): Session? = sessions.firstOrNull { it.setCount == 0 && it.start in workout.start..workout.end }

    /**
     * The session that a set done at [at] goes into, noted on the wrist in the workout that began there at [start]: the one that goes by it, or else the nearest
     * one of the phone that wasn't over by then, or a new one. Whoever ended a workout on the wrist and began another there meant it, so one that has
     * a set of the wrist is never the other's. Nor is an [estimated] set put into one of the phone: with a guess in it, a session can't be matched with
     * what was measured at the time any more. One that was wholly written down once it was over may have the very same sets, so it stays apart, and so does one
     * that the person had [ended][Session.ended] before that workout began.
     */
    public fun ofWrist(sessions: List<Session>, start: Long, at: Long, estimated: Boolean = false): Session {
        sessions.firstOrNull { it.isOf(start) }?.let { return it }
        val known = if (estimated) emptyList() else sessions.filter { s ->
            val sets = s.exercises.flatMap { it.sets }
            sets.none { it.wrist || it.estimated } && (sets.isEmpty() || sets.any { !it.later }) && !(s.ended && start > (s.doneAt ?: start))
        }
        val near = known.filter { it.apart(at, at) < OVER_S }.minByOrNull { it.apart(at, at) }
        return when {
            near == null -> Session(start.toString(), start, emptyList())
            start < near.start -> near.copy(id = start.toString(), start = start, starts = near.starts + near.start)
            else -> near.copy(starts = near.starts + start)
        }
    }

    /**
     * The session of a page that was opened at [start]: the one that began with it, or else the one going on at [now], which the wrist may have begun since.
     * With none going on the page stays with the last one that somebody [ended][Session.ended] since it was opened, for it was about that one until then.
     * With [alone] a new one was asked for while there was such a one. Null when there is none yet.
     */
    public fun ofPage(sessions: List<Session>, start: Long, now: Long, alone: Boolean = false): Session? {
        sessions.firstOrNull { it.isOf(start) }?.let { return it }
        return if (alone) null else underWay(sessions, now) ?: sessions.filter { it.ended && (it.doneAt ?: 0) > start }.maxByOrNull { it.doneAt ?: 0 }
    }

    /**
     * The session that a set done at [at] goes into, noted on such a page. A new one begins with the page, unless that was opened long before the first set;
     * one that is [over] when it is written down always does.
     */
    public fun ofPhone(sessions: List<Session>, start: Long, at: Long, alone: Boolean = false, over: Boolean = false): Session {
        val session = ofPage(sessions, start, at, alone)
        return when {
            session == null -> if (over || at - start <= MAX_REST_S) Session(start.toString(), start, emptyList()) else Session(at.toString(), at, emptyList(), starts = listOf(start))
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
            doneAt = listOfNotNull(first.doneAt, second.doneAt).maxOrNull(),
        )
    }

    /** Seconds between this session and what went on from [from] to [to]. */
    private fun Session.apart(from: Long, to: Long): Long = maxOf(from - end, start - to, 0)

    /** With the sets of each exercise by their time, and the exercises by their first one: what the wrist noted may come after what was done later. */
    private fun Session.inOrder(): Session =
        copy(exercises = exercises.map { e -> e.copy(sets = e.sets.sortedBy { it.at }) }.sortedBy { e -> e.sets.firstOrNull()?.at ?: Long.MAX_VALUE })

    /**
     * Seconds from the set before (of any exercise), from when its movement [ended][Entry.restFrom], to each set of [session], by the set's time. Between two
     * estimated sets the pause is real; between an estimated and a measured one it isn't known. One written down later had none.
     */
    public fun rests(session: Session): Map<Long, Int> = session.exercises.flatMap { it.sets }.filter { !it.later }.sortedBy { it.at }
        .zipWithNext().filter { (a, b) -> a.estimated == b.estimated }
        .mapNotNull { (a, b) -> (b.at - a.restFrom).takeIf { it in 1..MAX_REST_S }?.let { b.at to it.toInt() } }.toMap()

    /**
     * [session] once the clock of the wrist is put right: the workout that was taken to have begun at [from] did at [start]. Its estimated sets are [by] seconds
     * later, or [all] that the wrist noted in it: those of the workout that it [said] to have begun then, for another one may have been joined with it. Those of
     * the phone stay where they are, and no session begins after its first set. One written down once the session was over goes along with the one that it
     * stands after. A session that the person had ended is so still.
     */
    public fun shift(session: Session, start: Long, by: Long, all: Boolean, from: Long = session.start, said: Long = from): Session {
        var goes = false
        val going = session.exercises.flatMap { it.sets }.sortedBy { it.at }.filter { set ->
            if (!set.later) goes = (set.estimated || all && set.wrist) && (set.said?.let { it.start == said } ?: (set.estimated || set.at >= from))
            goes
        }.toSet()
        val moved = session.copy(
            exercises = session.exercises.map { e -> e.copy(sets = e.sets.map { if (it in going) it.copy(at = it.at + by, stopped = it.stopped?.plus(by), estimated = !it.later) else it }) },
        ).inOrder()
        val begins = minOf(if (session.start == from) start else session.start, moved.exercises.firstOrNull()?.sets?.firstOrNull()?.at ?: Long.MAX_VALUE)
        return moved.copy(
            id = begins.toString(), start = begins, starts = (session.starts + session.start + start).distinct() - begins,
            doneAt = if (session.ended) maxOf(session.doneAt ?: 0, moved.end) else session.doneAt,
        )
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
        val place = place(sessions, session, exercise, warmUp)
        return (place.left.firstOrNull() ?: place.last)?.copy(warmUp = place.warmUp)
    }

    /** How many sets like the [next] one came in a row the last time, from that one on: whoever writes a session down once it is over does it in one go. */
    public fun alike(sessions: List<Session>, session: Session, exercise: String, warmUp: Boolean? = null): Int {
        val left = place(sessions, session, exercise, warmUp).left
        return left.takeWhile { it.reps == left[0].reps && it.kg == left[0].kg }.size.coerceAtLeast(1)
    }

    /** Whether what comes is a [warmUp], what the last time still had of that kind from there on, and the [last] set done here to go on from. */
    private class Place(val warmUp: Boolean, val left: List<Entry>, val last: Entry?)

    private fun place(sessions: List<Session>, session: Session, exercise: String, warmUp: Boolean?): Place {
        val done = session.exercises.firstOrNull { same(it.name, exercise) }?.sets.orEmpty().sortedBy { it.at }
        val last = previous(sessions, exercise, session.start)?.sets.orEmpty().sortedBy { it.at }
        val warm = warmUp ?: (done.all { it.warmUp } && done.size < last.takeWhile { it.warmUp }.size)
        val here = done.filter { it.warmUp == warm }
        val then = last.filter { it.warmUp == warm }
        val left = if (here.size <= then.size && here.indices.all { here[it].kg == then[it].kg }) then.drop(here.size) else emptyList()
        return Place(warm, left, here.lastOrNull() ?: done.lastOrNull())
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

    /**
     * Adds [count] sets like [set] to a session that is over, after all that it has: nobody knows when they were done. The first ones of a session stand
     * [around] a time that is surely of it, as the middle of its workout, for another record may take the place of that one, and begin at another time.
     */
    public fun addLater(session: Session, exercise: String, set: Entry, around: Long = session.start, count: Int = 1): Session =
        (1..count).fold(session) { so, _ -> add(so, exercise, set.copy(at = maxOf(so.end, around), estimated = false, wrist = false, later = true, said = null, stopped = null)) }

    /** [session] once the person says, [at] this time, that they are done. The page opened at [start] on which they say it goes on being of it. */
    public fun finish(session: Session, at: Long, start: Long = session.start): Session =
        session.copy(doneAt = maxOf(at, session.end), starts = if (session.isOf(start)) session.starts else session.starts + start)

    /** [session] when that was a mistake: it goes on. */
    public fun resume(session: Session): Session = session.copy(doneAt = null)

    /** Takes out [set] of [exercise], one alone even when two are alike; an exercise left with none goes too. The same session when it isn't there. */
    public fun remove(session: Session, exercise: String, set: Entry): Session = session.copy(
        exercises = session.exercises.mapNotNull { e -> if (e.name != exercise) e else e.copy(sets = e.sets - set).takeIf { it.sets.isNotEmpty() } },
    )

    /** Takes out the sets that stand [at] these times, whichever exercise they are of; one left with none goes too. */
    public fun without(session: Session, at: Collection<Long>): Session = session.copy(
        exercises = session.exercises.mapNotNull { e -> e.copy(sets = e.sets.filter { it.at !in at }).takeIf { it.sets.isNotEmpty() } },
    )

    /** Puts [new] in the place of [old], one alone even when two are alike. The same session when [old] isn't there. */
    public fun replace(session: Session, exercise: String, old: Entry, new: Entry): Session = session.copy(
        exercises = session.exercises.map { e ->
            val i = if (e.name == exercise) e.sets.indexOf(old) else -1
            if (i < 0) e else e.copy(sets = e.sets.mapIndexed { n, set -> if (n == i) new else set })
        },
    )

    /**
     * The set of which the wrist [said] this. One kept before that was written down is known only by the time that it was logged [at], as far as is known by now:
     * where another had that second by the time it got here, it stands at the next one that was free, as [add] does.
     */
    public fun ofWristAt(session: Session, said: Said, at: Long): Entry? {
        val sets = session.exercises.flatMap { it.sets }.associateBy { it.at }
        return sets.values.firstOrNull { it.said == said }
            ?: generateSequence(at) { it + 1 }.map { sets[it] }.takeWhile { it != null }.firstOrNull { it?.wrist == true && it.said == null }
    }

    /** Takes out the set of which the wrist [said] this, as [ofWristAt] finds it, and none of the phone; the same session when it isn't there. */
    public fun takeBack(session: Session, said: Said, at: Long): Session {
        val set = ofWristAt(session, said, at) ?: return session
        return session.exercises.filter { set in it.sets }.fold(session) { left, e -> remove(left, e.name, set) }
    }

    /**
     * What of [session] was done between [from] and [to]. The time of a set that was written down later says nothing, so it is of the same as the one that it
     * stands after; with none before it, it goes by where it was put.
     */
    public fun doneFrom(session: Session, from: Long, to: Long): Session {
        var before: Entry? = null
        val done = session.exercises.flatMap { it.sets }.sortedBy { it.at }.filter { set ->
            val of = before?.takeIf { set.later } ?: set
            before = of
            of.at in from..to
        }.toSet()
        return session.copy(exercises = session.exercises.map { e -> e.copy(sets = e.sets.filter { it in done }) }.filter { it.sets.isNotEmpty() })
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
