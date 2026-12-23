package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * How far the heart rate fell 1 and 2 minutes after the workout ended (idea 032). It counts from the end,
 * not from the peak: a peak in the middle of a run is followed by more running, which says nothing about recovery.
 */
public data class HeartRateRecovery(
    val endBpm: Int,
    val drop1MinBpm: Int?,
    val drop2MinBpm: Int?,
) {
    public data class Sample(val timeSeconds: Long, val bpm: Int)

    public companion object {
        /** How long before the end the last reading may be; all-day readings come about once a minute. */
        private const val BEFORE_END_SECONDS = 60L
        private const val WINDOW_SECONDS = 30L

        /** Null without a reading at the end, or without one after it that is no higher. */
        public fun compute(samples: List<Sample>, endSeconds: Long): HeartRateRecovery? {
            val valid = samples.filter { it.bpm > 0 }
            val end = valid.filter { it.timeSeconds in endSeconds - BEFORE_END_SECONDS..endSeconds }.maxByOrNull { it.timeSeconds } ?: return null
            fun drop(after: Long): Int? {
                val target = endSeconds + after
                return valid.filter { it.timeSeconds > endSeconds && abs(it.timeSeconds - target) <= WINDOW_SECONDS }
                    .minByOrNull { abs(it.timeSeconds - target) }
                    ?.let { end.bpm - it.bpm }?.takeIf { it >= 0 }
            }
            val one = drop(60)
            val two = drop(120)
            return if (one == null && two == null) null else HeartRateRecovery(end.bpm, one, two)
        }
    }
}
