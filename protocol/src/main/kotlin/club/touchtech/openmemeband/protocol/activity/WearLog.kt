package club.touchtech.openmemeband.protocol.activity

/**
 * When a band came off the wrist and went back on (idea 026). What it says of that as it happens is only known while the phone was
 * connected: a stretch cut by a disconnection ends there, since nobody was listening afterwards. Its own notes ([BandUse.worn]) go on
 * without the phone.
 */
public object WearLog {
    public enum class Event { ON, OFF, UNKNOWN }

    /** [at] in Unix seconds. */
    public data class Entry(val at: Long, val event: Event)

    public data class Span(val start: Long, val end: Long)

    /** The entry to add for [event], or null when the log already says so. */
    public fun next(log: List<Entry>, event: Event, at: Long): Entry? {
        // Of two in the same second, the later one is further down.
        val last = log.sortedBy { it.at }.lastOrNull()
        // Without a reading before it, a disconnection says nothing.
        if (last == null) return if (event == Event.UNKNOWN) null else Entry(at, event)
        return if (last.event == event || at < last.at) null else Entry(at, event)
    }

    /** Stretches off the wrist inside [from] until [to]; one still going on counts up to [to]. */
    public fun offSpans(log: List<Entry>, from: Long, to: Long): List<Span> {
        val sorted = log.sortedBy { it.at }
        return sorted.mapIndexedNotNull { i, entry ->
            if (entry.event != Event.OFF) return@mapIndexedNotNull null
            val start = maxOf(entry.at, from)
            val end = minOf(sorted.getOrNull(i + 1)?.at ?: to, to)
            if (end - start >= MIN_SECONDS) Span(start, end) else null
        }
    }

    /** The seconds of [from] until [to] in which the band was reporting at all. */
    public fun knownSeconds(log: List<Entry>, from: Long, to: Long): Long {
        val sorted = log.sortedBy { it.at }
        return sorted.withIndex().filter { it.value.event != Event.UNKNOWN }.sumOf { (i, entry) ->
            (minOf(sorted.getOrNull(i + 1)?.at ?: to, to) - maxOf(entry.at, from)).coerceAtLeast(0L)
        }
    }

    /** The seconds on the wrist in [from] until [to]; null when the log doesn't tell all of that time. */
    public fun wornSeconds(log: List<Entry>, from: Long, to: Long): Long? =
        if (knownSeconds(log, from, to) < to - from) null else to - from - offSpans(log, from, to).sumOf { it.end - it.start }

    /** Shorter ones are the band being shifted on the arm. */
    private const val MIN_SECONDS = 60L
}
