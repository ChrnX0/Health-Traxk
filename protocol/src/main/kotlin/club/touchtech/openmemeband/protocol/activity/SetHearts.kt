package club.touchtech.openmemeband.protocol.activity

/**
 * How high the heart rate went with each set of a strength session, from the readings of every few seconds that a recorded workout has.
 *
 * A set is noted when it is over, and the wrist sees the heart rate late: in the public workouts that this was tried on, which say when every
 * set began and ended, it was at its highest 15 seconds after the end in the middle case. Hence the seconds after the note. How many are taken
 * is this app's choice, and what came of it is in docs/metricas-novas.md.
 */
public object SetHearts {
    /** How long before it was noted a set may have begun, and how long after the heart rate may go on rising. */
    public const val BEFORE_S: Int = 60
    public const val AFTER_S: Int = 30

    /** So long before the next set is noted, that one has begun. */
    private const val NEXT_S = 30

    /** Two sets can't be done in less: these were noted in one go, and nothing says when each was. */
    private const val APART_S = 20

    /** The highest of each set of [session], by its [StrengthLog.Entry.at]. Without a time of its own, or with less than half of it read, a set has none. */
    public fun of(session: StrengthLog.Session, rates: HeartRates): Map<Long, Int> {
        val times = session.exercises.flatMap { it.sets }.filter { !it.estimated }.map { it.at }.distinct().sorted()
        if (times.isEmpty()) return emptyMap()
        val read = rates.stretches(times.first() - BEFORE_S, times.last() + AFTER_S)
        return times.indices.mapNotNull { i ->
            val at = times[i]
            val before = times.getOrNull(i - 1)
            val next = times.getOrNull(i + 1)
            if (before != null && at - before < APART_S || next != null && next - at < APART_S) return@mapNotNull null
            val from = maxOf(at - BEFORE_S, before ?: Long.MIN_VALUE)
            val to = minOf(at + AFTER_S, (next ?: Long.MAX_VALUE) - NEXT_S).coerceAtLeast(at)
            highest(read, from, to)?.let { at to it }
        }.toMap()
    }

    private fun highest(read: List<HeartRates.Stretch>, from: Long, to: Long): Int? {
        val seconds = read.sumOf { (minOf(to, it.times.last()) - maxOf(from, it.times.first())).coerceAtLeast(0) }
        if (seconds * 2 < to - from) return null
        return read.maxOfOrNull { s -> s.times.indices.maxOf { if (s.times[it] in from..to) s.bpm[it] else 0 } }
    }
}
