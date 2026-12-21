package club.touchtech.openmemeband.protocol.activity

/**
 * What the user said about a sleep session the band got wrong: it wasn't sleep, it was a nap, or it was
 * the night. The session itself is never changed; a mark is only looked up when sessions are read.
 */
public object SleepMarks {
    public enum class Kind { HIDDEN, NAP, NIGHT }

    /** A mark on the session that ran [start]–[end] (epoch seconds) when it was made. */
    public data class Mark(val start: Long, val end: Long, val kind: Kind)

    /**
     * The mark for the session [start]–[end]: the one made on the same start, else one made on a session
     * that shares at least half of its own time and half of this one's. A re-sync can move a session's
     * edges a little; a night is never hidden because of a mark on a nap inside it.
     */
    public fun find(marks: Collection<Mark>, start: Long, end: Long): Mark? {
        val near = marks.filter { shares(it, start, end) }
        return near.firstOrNull { it.start == start } ?: near.maxByOrNull { overlap(it, start, end) }
    }

    private fun overlap(m: Mark, start: Long, end: Long) = minOf(m.end, end) - maxOf(m.start, start)

    private fun shares(m: Mark, start: Long, end: Long): Boolean {
        val shared = overlap(m, start, end)
        return shared > 0 && shared * 2 >= m.end - m.start && shared * 2 >= end - start
    }
}
