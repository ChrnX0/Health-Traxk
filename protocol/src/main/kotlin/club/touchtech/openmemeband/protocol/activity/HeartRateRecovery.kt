package club.touchtech.openmemeband.protocol.activity

/**
 * Estimates heart-rate recovery drop at 1 and 2 minutes after the workout's peak heart rate,
 * when post-peak samples exist within a ±15s window.
 * Idea 032: Post-workout HR recovery.
 */
public data class HeartRateRecovery(
    val peakBpm: Int,
    val peakTimeSeconds: Long,
    val drop1MinBpm: Int?,
    val drop2MinBpm: Int?,
) {
    public data class Sample(val timeSeconds: Long, val bpm: Int)

    public companion object {
        private const val WINDOW_SECONDS = 15L

        public fun compute(samples: List<Sample>): HeartRateRecovery? {
            val valid = samples.filter { it.bpm > 0 }.sortedBy { it.timeSeconds }
            if (valid.size < 2) return null
            val peak = valid.maxByOrNull { it.bpm } ?: return null
            val at60 = closestInWindow(valid, peak.timeSeconds + 60L)
            val at120 = closestInWindow(valid, peak.timeSeconds + 120L)
            if (at60 == null && at120 == null) return null
            return HeartRateRecovery(
                peakBpm = peak.bpm,
                peakTimeSeconds = peak.timeSeconds,
                drop1MinBpm = at60?.let { (peak.bpm - it.bpm).coerceAtLeast(0) },
                drop2MinBpm = at120?.let { (peak.bpm - it.bpm).coerceAtLeast(0) },
            )
        }

        private fun closestInWindow(samples: List<Sample>, target: Long): Sample? =
            samples
                .filter { it.timeSeconds in (target - WINDOW_SECONDS)..(target + WINDOW_SECONDS) }
                .minByOrNull { kotlin.math.abs(it.timeSeconds - target) }
    }
}
