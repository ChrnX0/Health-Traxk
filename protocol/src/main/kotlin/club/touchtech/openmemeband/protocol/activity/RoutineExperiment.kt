package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.roundToInt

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
    /** How far apart the middle half of the nights in each group lies, in minutes; null below four nights. */
    public val withSpreadMinutes: Int? = null,
    public val withoutSpreadMinutes: Int? = null,
    /** What else sets the two groups apart, largest difference first: any of it could explain [durationDeltaMinutes]. */
    public val confounders: List<Confounder> = emptyList(),
    /** The nights compared, as days since 1970, newest first. */
    public val withDays: List<Long> = emptyList(),
    public val withoutDays: List<Long> = emptyList(),
) {
    /** [key] is a diary factor, or null for the days off. Shares are 0..1 of each group's nights. */
    public data class Confounder(public val key: String?, public val withShare: Double, public val withoutShare: Double)

    /** The difference is no larger than what one night varies to the next anyway. */
    public val withinVariation: Boolean
        get() {
            val delta = durationDeltaMinutes ?: return false
            val spread = maxOf(withSpreadMinutes ?: return false, withoutSpreadMinutes ?: return false)
            return abs(delta) <= spread / 2
        }

    public enum class Strength { INSUFFICIENT, PRELIMINARY, MODERATE }

    public data class NightRow(
        public val recordedMinutes: Int?,
        public val quality: Int?,
        public val factors: Set<String>,
        /** Days since 1970. */
        public val day: Long? = null,
        /** Whether it ended on a day without work or school ([WorkCalendar.works]). */
        public val off: Boolean = false,
        /** Whether the diary was filled in. Without it, a factor missing from [factors] is unknown, not absent. */
        public val logged: Boolean = true,
    )

    public companion object {
        private const val NOTABLE_SHARE = 0.3
        private const val MIN_GROUP = 3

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
                withSpreadMinutes = spread(withFactor),
                withoutSpreadMinutes = spread(withoutFactor),
                confounders = confounders(factorKey, withFactor, withoutFactor),
                withDays = withFactor.mapNotNull { it.day }.sortedDescending(),
                withoutDays = withoutFactor.mapNotNull { it.day }.sortedDescending(),
            )
        }

        private fun spread(rows: List<NightRow>): Int? {
            val minutes = rows.mapNotNull { it.recordedMinutes?.takeIf { m -> m > 0 } }.sorted()
            if (minutes.size < 4) return null
            fun at(share: Double): Double {
                val position = share * minutes.lastIndex
                val low = position.toInt()
                return minutes[low] + (position - low) * (minutes[minOf(low + 1, minutes.lastIndex)] - minutes[low])
            }
            return (at(0.75) - at(0.25)).roundToInt()
        }

        private fun confounders(factorKey: String, with: List<NightRow>, without: List<NightRow>): List<Confounder> {
            if (minOf(with.size, without.size) < MIN_GROUP) return emptyList()
            fun share(rows: List<NightRow>, test: (NightRow) -> Boolean) = rows.count(test).toDouble() / rows.size
            val others = (with + without).flatMapTo(sortedSetOf()) { it.factors } - factorKey
            val factors = others.map { key -> Confounder(key, share(with) { key in it.factors }, share(without) { key in it.factors }) }
            val off = Confounder(null, share(with) { it.off }, share(without) { it.off })
            return (factors + off).filter { abs(it.withShare - it.withoutShare) >= NOTABLE_SHARE }
                .sortedByDescending { abs(it.withShare - it.withoutShare) }
        }

        private fun meanQuality(rows: List<NightRow>): Double? {
            val qualities = rows.mapNotNull { it.quality?.takeIf { q -> q in 1..5 } }
            return qualities.takeIf { it.size >= 3 }?.average()
        }
    }
}
