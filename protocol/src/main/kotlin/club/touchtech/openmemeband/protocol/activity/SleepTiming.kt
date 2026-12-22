package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.roundToInt

/** A personal bedtime reference in local minutes after midnight. */
public data class SleepTiming(val typicalMinute: Int, val usualDeviationMinutes: Int, val nights: Int) {
    public fun difference(minute: Int): Int = signedDifference(minute, typicalMinute)

    public companion object {
        private const val DAY = 24 * 60
        private const val MEDIAN_NIGHTS = 7

        public fun localMinute(epochSeconds: Long, offsetSeconds: Int): Int =
            (Math.floorMod(epochSeconds + offsetSeconds, 86_400L) / 60).toInt()

        public fun from(minutes: List<Int>): SleepTiming? {
            if (minutes.size < 3) return null
            val anchor = minutes.minBy { candidate -> minutes.sumOf { abs(signedDifference(it, candidate)) } }
            val typical = Math.floorMod(anchor + median(minutes.map { signedDifference(it, anchor) }), DAY)
            val deviations = minutes.map { abs(signedDifference(it, typical)) }
            // With few nights the median ignores the odd one out: 23:53, 00:05 and 23:53 would vary by 0.
            val middle = median(deviations)
            val usual = if (minutes.size < MEDIAN_NIGHTS || middle == 0) deviations.average().roundToInt() else middle
            return SleepTiming(typical, usual, minutes.size)
        }

        private fun signedDifference(value: Int, reference: Int): Int =
            Math.floorMod(value - reference + DAY / 2, DAY) - DAY / 2

        private fun median(values: List<Int>): Int {
            val sorted = values.sorted()
            return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
        }
    }
}
