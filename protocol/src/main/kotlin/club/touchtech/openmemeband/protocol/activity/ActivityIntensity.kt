package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.Span
import java.util.TreeMap

/**
 * Minutes of moderate and vigorous activity.
 *
 * A Band 10 gives each minute a code of its own, and that one counts: see "Intensity on a Band 10" in
 * docs/protocol/spec-activity-daily.md for what it means and how that was checked. A minute without it (an
 * import, or a code nobody has seen explained) is worked out here instead, from the same readings:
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

    /**
     * [time] is the start of the minute (Unix s); [heartRate] its average, when there is one. [band] is the code in
     * that minute's own record, null when it didn't come from the band's file.
     */
    public data class Minute(public val time: Long, public val steps: Int?, public val heartRate: Int?, public val band: Int? = null)

    /** What a minute was. [estimated] when it was worked out here, without the band's own code. */
    public data class Reading(public val level: Level, public val estimated: Boolean)

    public data class Bout(public val start: Long, public val end: Long, public val level: Level)

    public const val MODERATE_STEPS: Int = 100
    public const val VIGOROUS_STEPS: Int = 130
    public const val MODERATE_HEART_PERCENT: Int = 64
    public const val VIGOROUS_HEART_PERCENT: Int = 77

    /** The band's codes. [BAND_NONE] is a minute it looked at and found neither. */
    public const val BAND_MODERATE: Int = 3
    public const val BAND_VIGOROUS: Int = 4
    public const val BAND_NONE: Int = 7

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
     * The active minutes among [minutes], by when they start; the others aren't there. Everything that shows or
     * sends active minutes counts them from here, so that no two places disagree.
     *
     * While a workout is recorded the band writes a minute's code in the record of the next one. Where that gives a
     * minute two codes, at the start of a workout, the harder one stays.
     */
    public fun levels(minutes: List<Minute>, workouts: List<Span>, maxHeartRate: Int?): Map<Long, Reading> {
        val out = TreeMap<Long, Reading>()
        fun recorded(time: Long) = workouts.any { time < it.end && time + MINUTE > it.start }
        fun put(time: Long, reading: Reading) {
            val have = out[time]
            if (have == null || reading.level > have.level) out[time] = reading
        }
        for (m in minutes.distinctBy { it.time }) {
            val band = when (m.band) {
                BAND_MODERATE -> Level.MODERATE
                BAND_VIGOROUS -> Level.VIGOROUS
                else -> null
            }
            if (band != null) {
                put(if (recorded(m.time - MINUTE)) m.time - MINUTE else m.time, Reading(band, estimated = false))
            } else if (m.band != BAND_NONE) {
                level(m, recorded(m.time), maxHeartRate)?.let { put(m.time, Reading(it, estimated = true)) }
            }
        }
        return out
    }

    /**
     * Minutes of the same level in a row, joined. They are cut on the hour, so that what comes later never
     * changes a stretch from an hour that is over.
     */
    public fun bouts(minutes: List<Minute>, workouts: List<Span>, maxHeartRate: Int?): List<Bout> {
        val out = ArrayList<Bout>()
        for ((time, reading) in levels(minutes, workouts, maxHeartRate)) {
            val last = out.lastOrNull()
            if (last != null && last.end == time && last.level == reading.level && Math.floorMod(time, HOUR) != 0L) {
                out[out.lastIndex] = last.copy(end = time + MINUTE)
            } else {
                out += Bout(time, time + MINUTE, reading.level)
            }
        }
        return out
    }
}
