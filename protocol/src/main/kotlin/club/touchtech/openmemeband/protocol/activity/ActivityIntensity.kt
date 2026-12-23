package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.Span

/**
 * Minutes of moderate and vigorous activity, from what the band measured.
 *
 * - By steps: 100 a minute is moderate (3 METs) and 130 vigorous (6 METs) in adults, the rounded thresholds of
 *   the CADENCE-Adults study (Tudor-Locke et al. 2019, https://doi.org/10.1186/s12966-019-0769-6).
 * - By heart rate, only inside a recorded workout: from 64% of the highest rate moderate, from 77% vigorous
 *   (the definitions used by McAvoy et al. 2021, https://doi.org/10.1186/s12966-021-01096-w). Outside a workout
 *   heat, stress or coffee also raise it, so it says nothing about effort there.
 *
 * A minute takes the higher of the two. One without either reading is unknown, and isn't counted.
 */
public object ActivityIntensity {
    public enum class Level { MODERATE, VIGOROUS }

    /** [time] is the start of the minute (Unix s); [heartRate] its average, when there is one. */
    public data class Minute(public val time: Long, public val steps: Int?, public val heartRate: Int?)

    public data class Bout(public val start: Long, public val end: Long, public val level: Level)

    public const val MODERATE_STEPS: Int = 100
    public const val VIGOROUS_STEPS: Int = 130
    public const val MODERATE_HEART_PERCENT: Int = 64
    public const val VIGOROUS_HEART_PERCENT: Int = 77

    private const val MINUTE = 60L
    private const val HOUR = 3_600L

    public fun level(minute: Minute, inWorkout: Boolean, maxHeartRate: Int?): Level? {
        val steps = minute.steps ?: 0
        val share = if (inWorkout && maxHeartRate != null && maxHeartRate > 0) (minute.heartRate ?: 0) * 100 / maxHeartRate else 0
        return when {
            steps >= VIGOROUS_STEPS || share >= VIGOROUS_HEART_PERCENT -> Level.VIGOROUS
            steps >= MODERATE_STEPS || share >= MODERATE_HEART_PERCENT -> Level.MODERATE
            else -> null
        }
    }

    /**
     * Minutes of the same level in a row, joined. They are cut on the hour, so that what comes later never
     * changes a stretch from an hour that is over.
     */
    public fun bouts(minutes: List<Minute>, workouts: List<Span>, maxHeartRate: Int?): List<Bout> {
        val out = ArrayList<Bout>()
        for (m in minutes.distinctBy { it.time }.sortedBy { it.time }) {
            val inWorkout = workouts.any { m.time < it.end && m.time + MINUTE > it.start }
            val level = level(m, inWorkout, maxHeartRate) ?: continue
            val last = out.lastOrNull()
            if (last != null && last.end == m.time && last.level == level && Math.floorMod(m.time, HOUR) != 0L) {
                out[out.lastIndex] = last.copy(end = m.time + MINUTE)
            } else {
                out += Bout(m.time, m.time + MINUTE, level)
            }
        }
        return out
    }
}
