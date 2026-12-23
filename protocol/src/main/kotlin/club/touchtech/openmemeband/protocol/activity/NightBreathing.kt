package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/** Breathing over one night: breaths a minute on average, in the slowest and in the fastest stretch, and the [seconds] they were counted in. */
public data class NightBreathing(val average: Double, val low: Int, val high: Int, val seconds: Int) {
    public companion object {
        /** Less than this measured, in seconds, doesn't describe a night. This app's choice. */
        public const val MIN_S: Int = 1_800

        /** How much of the sleep from [start] to [end] (Unix seconds) the breaths were counted in, when it was [seconds]. */
        public fun quality(seconds: Int, start: Long, end: Long): MetricQuality =
            MetricQuality.of((seconds * 100L / maxOf(end - start, 1)).toInt(), seconds, minimum = MIN_S)

        /**
         * From the stretches that are long enough to count, each for the time it lasted between [start] and [end].
         * Null when that is too little of the sleep to speak for it.
         */
        public fun compute(stretches: List<BreathingStretch>, start: Long, end: Long): NightBreathing? {
            val counted = stretches.filter { it.counts }.map { it.rate to (minOf(it.end, end) - maxOf(it.start, start)).toInt() }.filter { (_, inside) -> inside > 0 }
            val seconds = counted.sumOf { (_, inside) -> inside }
            if (!quality(seconds, start, end).usable) return null
            val average = counted.sumOf { (rate, inside) -> rate * inside } * 10.0 / seconds
            return NightBreathing(average.roundToInt() / 10.0, counted.minOf { it.first }, counted.maxOf { it.first }, seconds)
        }
    }
}
