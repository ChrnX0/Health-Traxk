package club.touchtech.openmemeband.protocol.activity

/** Reduces a sleep trace to display buckets without assigning a stage to an empty interval. */
public fun sleepTimeline(
    segments: List<SleepSegment>,
    start: Long,
    end: Long,
    buckets: Int,
): List<SleepStage?> {
    require(buckets > 0)
    if (end <= start) return emptyList()
    val step = (end - start) / buckets.toDouble()
    return List(buckets) { index ->
        val from = start + index * step
        val to = from + step
        var largestOverlap = 0.0
        var stage: SleepStage? = null
        for (segment in segments) {
            val overlap = minOf(to, segment.end.toDouble()) - maxOf(from, segment.start.toDouble())
            if (overlap > largestOverlap) {
                largestOverlap = overlap
                stage = segment.stage
            }
        }
        stage
    }
}
