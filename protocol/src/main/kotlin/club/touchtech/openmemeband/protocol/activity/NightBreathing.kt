package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/** Breathing over one night, from the band's own rates: average, lowest and highest breaths a minute. */
public data class NightBreathing(val average: Double, val low: Int, val high: Int, val samples: Int) {
    public companion object {
        /** Fewer readings than this (half an hour of 10-minute packets) don't describe a night. */
        public const val MIN_SAMPLES: Int = 3

        /** [readings] that fall in [[start], [end]) Unix s, or null with fewer than [MIN_SAMPLES]. */
        public fun compute(readings: List<SleepReading>, start: Long, end: Long): NightBreathing? {
            val rates = readings.filter { it.time in start until end }.map { it.value }
            if (rates.size < MIN_SAMPLES) return null
            return NightBreathing((rates.average() * 10).roundToInt() / 10.0, rates.min(), rates.max(), rates.size)
        }
    }
}
