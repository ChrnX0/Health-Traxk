package club.touchtech.openmemeband.protocol.activity

/** The names to offer to whoever writes a strength set down. An exercise that is always called the same is one that has a history. */
public object ExerciseNames {
    /** A routine comes round in as many sessions as this, at most. */
    private const val ROUND = 7

    /** Sessions looked at to know what comes next: those of an older routine say nothing of this one. */
    private const val RECENT = 60

    /**
     * Up to [count] names, the person's [own] before the [common] ones, each in the order given. While one is being [typing] they are those with a word that
     * starts as each one [typed], first the ones that begin with it, and once a whole name is there all the others follow. When it isn't, [typed] is the
     * exercise chosen, and they are all the others. Of two that differ only by accents, plurals or marks the first is offered.
     */
    public fun offered(typed: String, own: List<String>, common: List<String>, typing: Boolean = true, count: Int = 6): List<String> {
        val all = (own + common).distinctBy(::key)
        val others = all.filter { key(it) != key(typed) }
        val looked = words(typed)
        if (!typing || looked.isEmpty()) return others.take(count)
        val (begin, have) = others.filter { name -> words(name).let { words -> looked.all { word -> words.any { it.goesOnFrom(word) } } } }
            .partition { words(it).first().goesOnFrom(looked.first()) }
        return (begin + have + if (others.size < all.size) others else emptyList()).distinct().take(count)
    }

    /**
     * Every name the person has used, the likeliest to come next in [session] first. It is taken to go on like one of the past sessions, set by set: what is
     * left of that one comes first, from the last exercise done here on, and then what is done already. The [current] exercise counts as done when it is one of
     * theirs. The other names follow, from the last one used. A warm-up isn't one of the sets, but after one comes the exercise that it was for.
     */
    public fun own(sessions: List<StrengthLog.Session>, session: StrengthLog.Session, current: String = ""): List<String> {
        val written = written(sessions)
        val (left, made) = course(sessions, session, written.keys, current)
        return (left + made + written.keys).distinct().map(written::getValue)
    }

    /**
     * The exercise of the next set of [session]: the first of its [own], while the past session that it goes on like has something left. One that isn't of that
     * session goes on for as many sets as it had the last time, or until another is begun when it was never done before: nothing tells in how many it is done.
     */
    public fun next(sessions: List<StrengthLog.Session>, session: StrengthLog.Session): String? {
        val written = written(sessions)
        val (left, made) = course(sessions, session, written.keys)
        val last = names(session).lastOrNull()
        if (last != null && last !in left && last !in made) {
            val before = StrengthLog.previous(sessions, last, session.start)?.sets.orEmpty().count { !it.warmUp }
            if (before == 0 || names(session.work()).count { it == last } < before) return written[last]
        }
        return left.firstOrNull()?.let(written::getValue)
    }

    /**
     * The sessions that the person goes through, in their turn for the one that comes after all of [sessions]: the exercise of each set of the last time, without
     * the warm-ups. The one whose turn it is comes first, then the one after it, then the others of the last two rounds, from the one done the longest ago.
     */
    public fun turns(sessions: List<StrengthLog.Session>): List<List<String>> {
        val past = past(sessions)
        if (past.isEmpty()) return emptyList()
        val due = routine(past, emptyList())
        val first = unlike(listOf(due, routine(past + listOf(due), emptyList())))
        val others = unlike(first + past.takeLast(2 * ROUND).asReversed()).take(ROUND).drop(first.size)
        val written = written(sessions)
        return (first + others.asReversed()).map { it.map(written::getValue) }
    }

    /** Every name used, as it was written the last time, from the last one used. */
    private fun written(sessions: List<StrengthLog.Session>): Map<String, String> =
        sessions.sortedByDescending { it.start }.flatMap { s -> s.exercises.map { it.name.trim() } }.filter { it.isNotEmpty() }
            .distinctBy(StrengthLog::key).associateBy(StrengthLog::key)

    /** The exercises of the sets left of the past session that [session] goes on like, those that come after the last one done here first, and of those done. */
    private fun course(sessions: List<StrengthLog.Session>, session: StrengthLog.Session, written: Set<String>, current: String = ""): Pair<List<String>, List<String>> {
        val past = past(sessions.filter { it.start < session.start })
        val here = names(session)
        val chosen = StrengthLog.key(current).takeIf { it in written && it != here.lastOrNull() }
        val done = here + listOfNotNull(chosen)
        val routine = routine(past, done)
        // Which set of its exercise each one is, and whether it is done already.
        val times = (names(session.work()) + listOfNotNull(chosen)).groupingBy { it }.eachCount()
        val (made, left) = routine.indices.partition { i -> routine.take(i + 1).count { it == routine[i] } <= (times[routine[i]] ?: 0) }
        val last = done.lastOrNull(routine::contains)
        val from = made.lastOrNull { i -> routine[i] == last } ?: routine.indexOf(last)
        val (before, after) = left.partition { it < from }
        val warmed = done.lastOrNull()?.takeIf { chosen == null && session.exercises.flatMap { it.sets }.maxBy { set -> set.at }.warmUp && it in written }
        return listOfNotNull(warmed) + (after + before).map(routine::get) to made.map(routine::get)
    }

    /** The exercise of each set of the latest [sessions], from the first to the last. One with nothing but warm-ups is none. */
    private fun past(sessions: List<StrengthLog.Session>): List<List<String>> =
        sessions.sortedByDescending { it.start }.asSequence().map { names(it.work()) }.filter { it.isNotEmpty() }.take(RECENT).toList().asReversed().toList()

    /**
     * The one of the [past] sessions that a session with these sets [done] goes on like: that with the most of its exercises, among those with the last one done.
     * Where that leaves many, or nothing is done yet, it is the one whose turn it is: the one that came after the last like the latest, or, in the first round of
     * a routine, the one that it began with.
     */
    private fun routine(past: List<List<String>>, done: List<String>): List<String> {
        val latest = past.lastOrNull() ?: return emptyList()
        val same = past.dropLast(1).indexOfLast { like(it, latest) }
        val due = if (same >= 0) past[same + 1] else past.takeLast(ROUND).first()
        val most = past.maxOf { common(it, done) }
        if (most == 0) return due
        val alike = past.filter { common(it, done) == most }
        val candidates = alike.filter { done.last() in it }.ifEmpty { alike }
        return if (due in candidates) due else candidates.last()
    }

    private fun common(one: List<String>, other: List<String>): Int = one.distinct().count(other::contains)

    /** Whether two sessions are one and the same of a routine: more than half of the exercises of either are in both. */
    private fun like(one: List<String>, other: List<String>): Boolean = 2 * common(one, other) > maxOf(one.distinct().size, other.distinct().size)

    /** The first of each kind. */
    private fun unlike(sessions: List<List<String>>): List<List<String>> =
        sessions.fold(emptyList()) { kept, session -> if (kept.any { like(it, session) }) kept else kept + listOf(session) }

    /** The exercise of each set of [session], in the order they were done. */
    private fun names(session: StrengthLog.Session): List<String> =
        session.exercises.flatMap { e -> e.sets.map { it.at to StrengthLog.key(e.name) } }.filter { it.second.isNotEmpty() }.sortedBy { it.first }.map { it.second }

    private fun String.goesOnFrom(typed: String) = startsWith(typed) || ExerciseMuscles.singular(this) == ExerciseMuscles.singular(typed)

    private fun words(text: String): List<String> = ExerciseMuscles.plain(text).split(MARKS).filter { it.isNotEmpty() }

    private fun key(name: String): String = words(name).joinToString(" ", transform = ExerciseMuscles::singular).ifEmpty { StrengthLog.key(name) }

    private val MARKS = Regex("[^\\p{L}\\p{N}]+")
}
