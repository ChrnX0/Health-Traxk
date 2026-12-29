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

    /** Readings with no hole between them. */
    internal class Stretch(val times: LongArray, val bpm: IntArray) {
        val seconds: Long = times.last() - times.first()
    }

    /** What was read from [from] to [to] (Unix s), cut wherever there is a hole: one odd second is no peak in it. */
    internal fun stretches(from: Long, to: Long): List<Stretch> {
        val places = (placeOf(from) until placeOf(to + 1)).filter { bpm[it] in POSSIBLE }
        val cuts = listOf(0) + (1 until places.size).filter { times[places[it]] - times[places[it - 1]] > MAX_GAP_S } + places.size
        return cuts.zipWithNext().filter { (begin, end) -> end > begin }.map { (begin, end) ->
            Stretch(LongArray(end - begin) { times[places[begin + it]] }, IntArray(end - begin) { bpm[places[begin + it]] }).smoothed()
        }
    }

    /** Each reading as the middle one of those around it, its two neighbours at least. */
    private fun Stretch.smoothed() = Stretch(
        times,
        IntArray(bpm.size) { i ->
            var first = (i - 1).coerceAtLeast(0)
            while (first > 0 && times[i] - times[first - 1] <= AROUND_S) first--
            var last = (i + 1).coerceAtMost(bpm.lastIndex)
            while (last < bpm.lastIndex && times[last + 1] - times[i] <= AROUND_S) last++
            bpm.copyOfRange(first, last + 1).apply { sort() }.let { it[it.size / 2] }
        },
    )

    public companion object {
        private val POSSIBLE = 25..250

        /** Readings further apart than this leave a hole in between. */
        internal const val MAX_GAP_S = 10

        /** The seconds before and after each one that say with it what the heart rate was. */
        private const val AROUND_S = 2

        /** [readings], each with its moment, in any order. A zero is a minute without one. */
        public fun of(readings: List<Pair<Long, Int>>): HeartRates {
            val sorted = readings.filter { (_, bpm) -> bpm > 0 }.sortedBy { it.first }
            return HeartRates(LongArray(sorted.size) { sorted[it].first }, IntArray(sorted.size) { sorted[it].second })
        }
    }
}
