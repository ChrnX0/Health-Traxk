package club.touchtech.openmemeband.protocol.activity

/** Summary of distinct valid heart-rate samples from a single, bounded resting session. */
public object RestingMeasurement {
    public data class Sample(public val epochSeconds: Long, public val bpm: Int)

    public data class Summary(
        public val samples: Int,
        public val medianBpm: Int,
        public val minimumBpm: Int,
        public val maximumBpm: Int,
        public val observedSeconds: Long,
    )

    /** The interval is half-open. Invalid readings and duplicate timestamps are excluded. */
    public fun summarize(start: Long, end: Long, samples: List<Sample>): Summary? {
        require(end > start)
        val readings = samples.filter { it.epochSeconds in start until end && it.bpm > 10 }
            .distinctBy { it.epochSeconds }.sortedBy { it.epochSeconds }
        if (readings.isEmpty()) return null
        val values = readings.map { it.bpm }.sorted()
        val mid = values.size / 2
        val median = if (values.size % 2 == 0) ((values[mid - 1].toLong() + values[mid]) / 2).toInt() else values[mid]
        return Summary(readings.size, median, values.first(), values.last(), readings.last().epochSeconds - readings.first().epochSeconds)
    }
}
