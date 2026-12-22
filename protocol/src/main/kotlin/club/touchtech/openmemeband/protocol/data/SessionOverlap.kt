package club.touchtech.openmemeband.protocol.data

/** A stretch of time something was recorded for, in Unix seconds; [end] is exclusive. */
public data class Span(val start: Long, val end: Long) {
    val seconds: Long get() = (end - start).coerceAtLeast(0)
}

/** Tells whether two records from different places are the same thing. */
public object SessionOverlap {
    /** What an activity from a file finds in the app's own history. */
    public enum class Match { NEW, SAME, OVERLAPS }

    public fun shared(a: Span, b: Span): Long = (minOf(a.end, b.end) - maxOf(a.start, b.start)).coerceAtLeast(0)

    /**
     * The same session, recorded twice: they share at least 80% of the shorter and half of the longer. A short
     * walk inside another app's long outing is not the same session.
     */
    public fun same(a: Span, b: Span): Boolean {
        val shared = shared(a, b)
        val shorter = minOf(a.seconds, b.seconds)
        val longer = maxOf(a.seconds, b.seconds)
        return shorter > 0 && shared * 10 >= shorter * 8 && shared * 2 >= longer
    }

    public fun match(candidate: Span, recorded: List<Span>): Match = when {
        recorded.any { same(candidate, it) } -> Match.SAME
        recorded.any { shared(candidate, it) > 0 } -> Match.OVERLAPS
        else -> Match.NEW
    }
}
