package club.touchtech.openmemeband.protocol.activity

/**
 * Compares two sleep periods (e.g. current 4 weeks vs previous 4 weeks) across recorded duration,
 * bedtime regularity, and optional perceived diary quality.
 * Idea 027: Multi-week period comparison.
 */
public data class SleepPeriodComparison(
    val current: Stats,
    val previous: Stats,
    val durationDeltaMinutes: Int?,
    val qualityDelta: Double?,
) {
    public data class NightEntry(
        val recordedMinutes: Int?,
        val bedtimeLocalMinute: Int,
        val perceivedQuality: Int?,
    )

    public data class Stats(
        val nights: Int,
        val medianMinutes: Int?,
        val bedtimeDeviationMinutes: Int?,
        val meanQuality: Double?,
    )

    public companion object {
        public fun compare(currentNights: List<NightEntry>, previousNights: List<NightEntry>): SleepPeriodComparison {
            val cur = summarize(currentNights)
            val prev = summarize(previousNights)
            val durationDelta = if (cur.medianMinutes != null && prev.medianMinutes != null) {
                cur.medianMinutes - prev.medianMinutes
            } else null
            val qualityDelta = if (cur.meanQuality != null && prev.meanQuality != null) {
                cur.meanQuality - prev.meanQuality
            } else null
            return SleepPeriodComparison(cur, prev, durationDelta, qualityDelta)
        }

        private fun summarize(nights: List<NightEntry>): Stats {
            val baseline = SleepBaseline.from(nights.map { it.recordedMinutes })
            val timing = SleepTiming.from(nights.map { it.bedtimeLocalMinute })
            val qualities = nights.mapNotNull { it.perceivedQuality?.takeIf { q -> q in 1..5 } }
            val meanQuality = qualities.takeIf { it.size >= 3 }?.average()
            return Stats(
                nights = nights.size,
                medianMinutes = baseline?.medianMinutes,
                bedtimeDeviationMinutes = timing?.usualDeviationMinutes,
                meanQuality = meanQuality,
            )
        }
    }
}
