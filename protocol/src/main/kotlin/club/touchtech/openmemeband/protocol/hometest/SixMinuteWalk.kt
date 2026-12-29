package club.touchtech.openmemeband.protocol.hometest

import kotlin.math.abs

/**
 * How far somebody gets in six minutes by walking as far as they can, and how far others like them do.
 *
 * The test is that of the European Respiratory Society and the American Thoracic Society (Holland and others, 2014, https://doi.org/10.1183/09031936.00150314):
 * up and down a flat, straight and hard course, resting as often as needed while the clock goes on. Two walks are done, half an hour apart, and the
 * longer one counts, for the second is mostly the longer. Outdoors it may be measured by the phone's own satellites, see [WalkMeter].
 */
public object SixMinuteWalk {
    public const val DURATION_MS: Long = 360_000

    /** What healthy people alike in sex, age and body walk: [metres] on average, and nine in ten of them from [least] to [most]. */
    public data class Expected(public val metres: Double, public val least: Double, public val most: Double)

    /**
     * By the first equation of Britto and others (2013, https://doi.org/10.1590/S1413-35552012005000122), from 617 healthy Brazilians: other countries walk
     * differently. [sex] is 1 for men and 2 for women, as in UserProfile. Null for whoever is younger, older, lighter or heavier than those people were.
     */
    public fun expected(sex: Int, ageYears: Int, heightCm: Double, weightKg: Double): Expected? {
        if (sex !in 1..2 || ageYears !in AGES || heightCm <= 0) return null
        val index = weightKg / (heightCm / 100).let { it * it }
        if (index !in INDEXES) return null
        val metres = 890.46 - 6.11 * ageYears + 0.0345 * ageYears * ageYears + (if (sex == 1) 48.87 else 0.0) - 4.87 * index
        return Expected(metres, metres - NINE_IN_TEN * ERROR_M, metres + NINE_IN_TEN * ERROR_M)
    }

    /** The ages, in whole years, and the body mass indexes that [expected] knows. */
    public val AGES: IntRange = 19..79
    public val INDEXES: ClosedFloatingPointRange<Double> = 18.0..40.0

    /**
     * By how many beats a minute the pulse of half of those people rose from before the walk to its end. A smaller rise is somebody who could have walked
     * faster, or whose medicine holds the pulse down.
     */
    public val USUAL_RISE: IntRange = 25..59

    /**
     * Whether two walks of the same person are further apart than chance alone puts them: 97.6 metres, as measured by phone in 53 healthy people from 21 to 63
     * years (Mazéas and others, 2023, https://doi.org/10.1371/journal.pone.0289874). A wheel pushed along behind them told no less, so it is the walkers who vary.
     */
    public fun differ(before: Double, now: Double): Boolean = abs(now - before) > BY_CHANCE_M

    public const val BY_CHANCE_M: Double = 97.56

    /**
     * Whether the [pulse] of somebody who rests speaks against the walk. This limit and the one of [tooHigh] are of the American Thoracic Society (2002,
     * https://doi.org/10.1164/ajrccm.166.1.at1102), whose test it was before the one above.
     */
    public fun tooFast(pulse: Int): Boolean = pulse > MOST_PULSE

    /** Whether a blood pressure at rest does. */
    public fun tooHigh(systolic: Int, diastolic: Int): Boolean = systolic > MOST_SYSTOLIC || diastolic > MOST_DIASTOLIC

    public const val MOST_PULSE: Int = 120
    public const val MOST_SYSTOLIC: Int = 180
    public const val MOST_DIASTOLIC: Int = 100

    /** Metres a second. The quickest walkers of all stay under 4.5. */
    internal const val FASTEST = 5.0

    /** The standard error of the estimate, and how many of them to either side hold nine in ten people. */
    private const val ERROR_M = 77.2
    private const val NINE_IN_TEN = 1.645

    /** What is said to whoever walks. The standard has these phrases and no others, for every word more makes people walk further. */
    public enum class Cue {
        FIVE_LEFT,
        FOUR_LEFT,
        HALFWAY,
        TWO_LEFT,
        ONE_LEFT,
        STOP,

        /** To whoever stands: to go on as soon as they can. */
        GO_ON,
    }

    /** Tells once when each [Cue] is due. */
    public class Cues {
        private var saidAt = 0L
        private var urgedAt: Long? = null

        /** [restingSinceMs] is when somebody stopped who hasn't gone on since. Both are counted from the start of the walk. */
        public fun at(elapsedMs: Long, restingSinceMs: Long?): Cue? {
            val minute = (elapsedMs / MINUTE_MS).coerceAtMost(6)
            // A phone that slept over some of them says the last one only.
            val cue = if (minute > saidAt / MINUTE_MS) {
                Cue.entries[minute.toInt() - 1]
            } else {
                Cue.GO_ON.takeIf { minute < 6 && restingSinceMs != null && urge(elapsedMs, restingSinceMs) }
            }
            if (cue == Cue.GO_ON) urgedAt = elapsedMs
            if (cue != null) saidAt = elapsedMs
            return cue
        }

        /** Every half minute, and never so near to another phrase that one is said into the other. */
        private fun urge(now: Long, since: Long): Boolean {
            val from = maxOf(since, urgedAt ?: since)
            return now - from >= URGE_MS && now - saidAt >= APART_MS && MINUTE_MS - now % MINUTE_MS >= APART_MS
        }
    }

    private const val MINUTE_MS = 60_000L
    private const val URGE_MS = 30_000L
    private const val APART_MS = 10_000L
}
