package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutStory.Effort
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What heart rate the pace of a run asks for, by the runner's own last ones. Over the paces of a run the two go along a straight line, which begins
 * where one only stands (Nuuttila et al. 2022, https://doi.org/10.1249/MSS.0000000000002968). So a run at another pace can be carried along the
 * line to this one, and all of them be held against each other.
 *
 * [paceS] is the pace of this run, in seconds a kilometre, and [usual] the middle one of the others. [each] has what every run comes to at this pace,
 * oldest first: the last is this one, with the heart rate that it had.
 */
public data class HeartAtPace(val paceS: Int, val usual: Int, val each: List<Run>) {
    public data class Run(val start: Long, val bpm: Int)

    /** How many runs this one was compared with. */
    public val others: Int get() = each.size - 1

    /** How far this run was from the usual, below zero when its heart rate was lower. */
    public val beats: Int get() = each.last().bpm - usual

    public val differs: Boolean get() = abs(beats) >= DIFFERS

    public companion object {
        /**
         * In the same controlled test the heart rate varies from one day to the next by 3 beats (Lamberts et al. 2009, https://doi.org/10.1519/JSC.0b013e3181a2dcdc)
         * to 5 (Lamberts et al. 2004, https://doi.org/10.1519/1533-4287(2004)18<641:VIHRDS>2.0.CO;2) where it varies least. From here on it is more than that.
         */
        public const val DIFFERS: Int = 6

        /** Null when it isn't known where the line begins, or with less than [WorkoutStory.MIN_OTHERS] of the [others] at a pace near enough to carry. */
        public fun of(run: Effort, others: List<Effort>): HeartAtPace? {
            val standing = standing(run.resting ?: return null)
            val pace = run.paceS?.takeIf { it > 0 } ?: return null
            val bpm = run.avgHr?.takeIf { it > standing } ?: return null
            val each = others.sortedBy { it.start }.mapNotNull { other ->
                val theirs = other.paceS?.takeIf { abs(it - pace) <= pace * NEAR } ?: return@mapNotNull null
                val heart = other.avgHr?.takeIf { it > standing } ?: return@mapNotNull null
                Run(other.start, carried(heart, standing, theirs, pace).roundToInt())
            }
            if (each.size < WorkoutStory.MIN_OTHERS) return null
            return HeartAtPace(pace, DayRibbon.median(each.map { it.bpm.toDouble() }).roundToInt(), each + Run(run.start, bpm))
        }

        /** The heart rate with which one stands, 26 beats above the [resting] one of the night (Nuuttila et al. 2022). */
        internal fun standing(resting: Int): Int = resting + 26

        /** What [bpm], measured at the pace [from], comes to at the pace [to], both in seconds a kilometre. */
        internal fun carried(bpm: Int, standing: Int, from: Int, to: Int): Double = standing + (bpm - standing) * from.toDouble() / to

        /** The share of its pace up to which another run is carried: the further, the more the runner's own line matters. A choice of this app. */
        private const val NEAR = 0.2
    }
}
