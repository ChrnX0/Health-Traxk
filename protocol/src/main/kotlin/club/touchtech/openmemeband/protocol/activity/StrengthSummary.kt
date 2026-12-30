package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry

/** What a session of the [StrengthLog] that is over adds up to. Facts only, and warm-ups are none of it. */
public data class StrengthSummary(
    val sets: Int,
    /** Reps times load over the sets that have a load, or null when none has. */
    val volumeKg: Double?,
    /** From the first set to the last, warm-ups too; null when not every set has a time of its own, or under a minute. */
    val seconds: Long?,
    /** The records that it took from an earlier session, by exercise. */
    val records: List<Pair<String, List<StrengthRecords.Kind>>>,
    /** Kilograms the last time and now, over the exercises that have a load both times. Null with none. */
    val kg: Change<Double>?,
    /** Repetitions the last time and now, over the sets with the body's own weight of the exercises that have some both times. Null with none. */
    val reps: Change<Int>?,
) {
    public data class Change<T>(val before: T, val now: T)

    public companion object {
        /** Of [session], among all [sessions], whose records are [exercises]. Null with no set that counts. */
        public fun of(session: StrengthLog.Session, sessions: List<StrengthLog.Session>, exercises: List<StrengthRecords.Exercise>): StrengthSummary? {
            val work = session.work()
            if (work.setCount == 0) return null
            val all = work.exercises.flatMap { it.sets }
            val every = session.exercises.flatMap { it.sets }
            val pairs = work.exercises.mapNotNull { e ->
                StrengthLog.previous(sessions, e.name, session.start)?.sets?.filter { !it.warmUp }?.let { before -> before to e.sets }
            }
            fun <T : Any> change(of: (List<Entry>) -> T?, plus: (T, T) -> T): Change<T>? = pairs
                .mapNotNull { (before, now) -> of(before)?.let { b -> of(now)?.let { Change(b, it) } } }
                .reduceOrNull { a, b -> Change(plus(a.before, b.before), plus(a.now, b.now)) }
            return StrengthSummary(
                sets = work.setCount,
                volumeKg = StrengthLog.volumeKg(all),
                seconds = if (every.all { it.timed }) (every.maxOf { it.at } - every.minOf { it.at }).takeIf { it >= 60 } else null,
                records = work.exercises.mapNotNull { e ->
                    val took = exercises.firstOrNull { it.isCalled(e.name) }?.takenBy(session.start)?.filter { it.before != null }?.map { it.kind }.orEmpty()
                    if (took.isEmpty()) null else e.name to took
                },
                kg = change(StrengthLog::volumeKg) { a, b -> a + b },
                reps = change({ sets -> sets.filter { it.kg == null }.sumOf { it.reps }.takeIf { it > 0 } }) { a, b -> a + b },
            )
        }
    }
}
