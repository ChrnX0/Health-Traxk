package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/** Lines a reading series up with a workout's splits by time (idea 057). Times in Unix seconds. */
public object SplitReadings {
    /** [share]: how much of the split the readings cover, 0..1. */
    public data class Average(val value: Int, val share: Double)

    /**
     * The time-weighted average of [readings] (time to value, oldest first) from [from] until [to]. A reading
     * stands for the time up to the next one, but no longer than [holdSeconds]: a gap isn't filled in.
     * Null when less than half of the split is covered.
     */
    public fun average(readings: List<Pair<Long, Int>>, from: Double, to: Double, holdSeconds: Int): Average? {
        if (to <= from) return null
        var covered = 0.0
        var sum = 0.0
        readings.forEachIndexed { i, (time, value) ->
            val until = minOf(readings.getOrNull(i + 1)?.first ?: Long.MAX_VALUE, time + holdSeconds)
            val seconds = minOf(until.toDouble(), to) - maxOf(time.toDouble(), from)
            if (seconds > 0) {
                covered += seconds
                sum += seconds * value
            }
        }
        val share = covered / (to - from)
        return if (share < 0.5) null else Average((sum / covered).roundToInt(), share.coerceAtMost(1.0))
    }

    /** Metres climbed between the points of one split; null unless every point has a height. */
    public fun ascent(heights: List<Double?>): Int? {
        if (heights.size < 2 || heights.any { it == null }) return null
        // Small ups and downs are the sensor, not the road: count a climb only once it passes the threshold.
        var low = heights.first()!!
        var total = 0.0
        for (h in heights.drop(1).map { it!! }) {
            if (h - low >= CLIMB) {
                total += h - low
                low = h
            } else if (h < low) {
                low = h
            }
        }
        return total.roundToInt()
    }

    private const val CLIMB = 2.0
}
