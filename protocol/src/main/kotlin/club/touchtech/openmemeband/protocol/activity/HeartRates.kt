package club.touchtech.openmemeband.protocol.activity

/**
 * Heart rates and when each was measured (Unix s), oldest first. Two arrays and not a list of readings: the six weeks that say what is
 * usual for a person hold some 50,000 of them, and as little objects they were megabytes made anew by every screen that opened.
 */
public class HeartRates(public val times: LongArray, public val bpm: IntArray) {
    public val size: Int get() = times.size

    init {
        require(times.size == bpm.size)
    }

    /** The place of the first one at [time] or later. */
    public fun placeOf(time: Long): Int {
        var from = 0
        var to = size
        while (from < to) {
            val middle = (from + to) ushr 1
            if (times[middle] < time) from = middle + 1 else to = middle
        }
        return from
    }

    /** These and the [others] in one. Of the same moment, these come first. */
    public operator fun plus(others: HeartRates): HeartRates {
        if (others.size == 0) return this
        val times = LongArray(size + others.size)
        val bpm = IntArray(times.size)
        var own = 0
        var other = 0
        for (i in times.indices) {
            val from = if (other == others.size || (own < size && this.times[own] <= others.times[other])) this else others
            val at = if (from === this) own++ else other++
            times[i] = from.times[at]
            bpm[i] = from.bpm[at]
        }
        return HeartRates(times, bpm)
    }

    public companion object {
        /** [readings], each with its moment, in any order. A zero is a minute without one. */
        public fun of(readings: List<Pair<Long, Int>>): HeartRates {
            val sorted = readings.filter { (_, bpm) -> bpm > 0 }.sortedBy { it.first }
            return HeartRates(LongArray(sorted.size) { sorted[it].first }, IntArray(sorted.size) { sorted[it].second })
        }
    }
}
