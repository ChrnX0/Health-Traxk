package club.touchtech.openmemeband.protocol.activity

/**
 * Local comparison of sleep duration and perceived quality on nights with vs without a selected
 * diary factor, including an explicit evidence-strength indicator based on sample sizes.
 * Ideas 038, 039, 040: Local history Q&A, personal experiments, and evidence strength.
 */
public data class RoutineExperiment(
    public val factorKey: String,
    public val withCount: Int,
    public val withoutCount: Int,
    public val withMedianMinutes: Int?,
    public val withoutMedianMinutes: Int?,
    public val durationDeltaMinutes: Int?,
    public val withMeanQuality: Double?,
    public val withoutMeanQuality: Double?,
    public val qualityDelta: Double?,
    public val strength: Strength,
) {
    public enum class Strength { INSUFFICIENT, PRELIMINARY, MODERATE }

    public data class NightRow(
        public val recordedMinutes: Int?,
        public val quality: Int?,
        public val factors: Set<String>,
    )

    public companion object {
        public fun evaluate(factorKey: String, nights: List<NightRow>): RoutineExperiment {
            val withFactor = nights.filter { factorKey in it.factors }
            val withoutFactor = nights.filter { factorKey !in it.factors }

            val withMedian = SleepBaseline.from(withFactor.map { it.recordedMinutes })?.medianMinutes
            val withoutMedian = SleepBaseline.from(withoutFactor.map { it.recordedMinutes })?.medianMinutes
            val durationDelta = if (withMedian != null && withoutMedian != null) {
                withMedian - withoutMedian
            } else {
                null
            }

            val withQuality = meanQuality(withFactor)
            val withoutQuality = meanQuality(withoutFactor)
            val qualityDelta = if (withQuality != null && withoutQuality != null) {
                withQuality - withoutQuality
            } else {
                null
            }

            val smallestGroup = minOf(withFactor.size, withoutFactor.size)
            val strength = when {
                smallestGroup < 3 -> Strength.INSUFFICIENT
                smallestGroup < 7 -> Strength.PRELIMINARY
                else -> Strength.MODERATE
            }

            return RoutineExperiment(
                factorKey = factorKey,
                withCount = withFactor.size,
                withoutCount = withoutFactor.size,
                withMedianMinutes = withMedian,
                withoutMedianMinutes = withoutMedian,
                durationDeltaMinutes = durationDelta,
                withMeanQuality = withQuality,
                withoutMeanQuality = withoutQuality,
                qualityDelta = qualityDelta,
                strength = strength,
            )
        }

        private fun meanQuality(rows: List<NightRow>): Double? {
            val qualities = rows.mapNotNull { it.quality?.takeIf { q -> q in 1..5 } }
            return qualities.takeIf { it.size >= 3 }?.average()
        }
    }
}
