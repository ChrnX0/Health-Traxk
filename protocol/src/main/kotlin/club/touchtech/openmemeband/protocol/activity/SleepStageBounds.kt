package club.touchtech.openmemeband.protocol.activity

/** Clip to the session and resolve overlaps in chronological order without filling gaps. */
public fun boundedSleepStages(start: Long, end: Long, stages: List<SleepSegment>): List<SleepSegment> {
    if (end <= start) return emptyList()
    var cursor = start
    return buildList {
        for (segment in stages.sortedBy { it.start }) {
            val from = maxOf(start, cursor, segment.start)
            val to = minOf(end, segment.end)
            if (to <= from) continue
            add(SleepSegment(from, to, segment.stage))
            cursor = to
        }
    }
}
