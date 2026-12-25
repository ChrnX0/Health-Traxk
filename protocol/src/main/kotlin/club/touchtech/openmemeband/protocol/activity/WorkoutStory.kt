package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The one thing worth saying about a workout: how it compares with the user's own last ones like it. It never
 * grades the workout and says nothing when there is too little to compare with.
 */
public object WorkoutStory {
    /**
     * [drop] is how far the heart rate fell in a minute, where it was read closely enough to be held against other workouts. [resting] is the resting
     * heart rate that was usual by then, only for a sport whose pace tells what heart rate to expect.
     */
    public data class Effort(
        val start: Long,
        val sport: Int,
        val seconds: Int,
        val distanceM: Int?,
        val paceS: Int?,
        val avgHr: Int?,
        val drop: PulseDrop?,
        val resting: Int? = null,
    )

    public enum class Kind {
        RECOVERED_FASTER, RECOVERED_SLOWER,
        FASTER_SAME_HEART, SLOWER_SAME_HEART, CALMER_SAME_PACE, HARDER_SAME_PACE,

        /** At another pace than the usual one: the heart rate is far from what [HeartAtPace] says that it asks for, or it is what it asks for. */
        CALMER_FOR_PACE, HARDER_FOR_PACE, FASTER_HEART_FOLLOWS, SLOWER_HEART_FOLLOWS,
        HEART_HIGHER, HEART_LOWER, USUAL, TOO_FEW,
    }

    /** [value] and [usual] are of what [kind] is about: beats, or seconds per km for the pace ones. [others] workouts were compared. */
    public data class Story(val kind: Kind, val value: Int?, val usual: Int?, val others: Int)

    public const val MIN_OTHERS: Int = 4
    public const val MAX_OTHERS: Int = 10

    /** Workouts within this share of the length are alike. */
    private const val ALIKE = 0.35
    private const val PACE_DIFFERS = 0.03
    private const val HEART_SAME = 3
    private const val HEART_DIFFERS = HeartAtPace.DIFFERS

    /** The most recent workouts before [w] in the same sport and about as long, newest first. */
    public fun alike(w: Effort, history: List<Effort>): List<Effort> = history
        .filter { it.sport == w.sport && it.start < w.start && near(w, it) }
        .sortedByDescending { it.start }.take(MAX_OTHERS)

    public fun of(w: Effort, history: List<Effort>): Story {
        val others = alike(w, history)
        if (others.size < MIN_OTHERS) return Story(Kind.TOO_FEW, null, null, others.size)
        fun usual(pick: (Effort) -> Int?): Pair<Int, Int>? = others.mapNotNull(pick).filter { it > 0 }
            .takeIf { it.size >= MIN_OTHERS }?.let { v -> DayRibbon.median(v.map(Int::toDouble)).roundToInt() to v.size }

        val drop = w.drop?.let { UsualDrop.of(it, others.mapNotNull(Effort::drop)) }
        if (w.drop != null && drop != null && drop.differs(w.drop)) {
            return Story(if (w.drop.bpm > drop.bpm) Kind.RECOVERED_FASTER else Kind.RECOVERED_SLOWER, w.drop.bpm, drop.bpm, drop.workouts)
        }
        val heart = usual { it.avgHr }
        val pace = usual { it.paceS }
        if (w.avgHr == null || w.avgHr <= 0 || heart == null) return Story(Kind.USUAL, null, null, others.size)
        val beats = w.avgHr - heart.first
        if (w.paceS != null && w.paceS > 0 && pace != null) {
            val change = (w.paceS - pace.first).toDouble() / pace.first
            val asked = HeartAtPace.of(w, others)
            if (asked != null) {
                val off = w.avgHr - asked.usual
                val samePace = abs(change) < PACE_DIFFERS
                fun byHeart(kind: Kind) = Story(kind, w.avgHr, asked.usual, asked.others)
                fun byPace(faster: Kind, slower: Kind) = Story(if (change < 0) faster else slower, w.paceS, pace.first, pace.second)
                return when {
                    off <= -HEART_DIFFERS -> byHeart(if (samePace) Kind.CALMER_SAME_PACE else Kind.CALMER_FOR_PACE)
                    off >= HEART_DIFFERS -> byHeart(if (samePace) Kind.HARDER_SAME_PACE else Kind.HARDER_FOR_PACE)
                    samePace -> byHeart(Kind.USUAL)
                    abs(beats) <= HEART_SAME -> byPace(Kind.FASTER_SAME_HEART, Kind.SLOWER_SAME_HEART)
                    else -> byPace(Kind.FASTER_HEART_FOLLOWS, Kind.SLOWER_HEART_FOLLOWS)
                }
            }
            if (abs(change) >= PACE_DIFFERS && abs(beats) <= HEART_SAME) {
                return Story(if (change < 0) Kind.FASTER_SAME_HEART else Kind.SLOWER_SAME_HEART, w.paceS, pace.first, pace.second)
            }
            if (abs(change) < PACE_DIFFERS && abs(beats) >= HEART_DIFFERS) {
                return Story(if (beats < 0) Kind.CALMER_SAME_PACE else Kind.HARDER_SAME_PACE, w.avgHr, heart.first, heart.second)
            }
        }
        if (abs(beats) >= HEART_DIFFERS) return Story(if (beats > 0) Kind.HEART_HIGHER else Kind.HEART_LOWER, w.avgHr, heart.first, heart.second)
        return Story(Kind.USUAL, w.avgHr, heart.first, heart.second)
    }

    private fun near(a: Effort, b: Effort): Boolean {
        val da = a.distanceM?.takeIf { it > 0 }
        val db = b.distanceM?.takeIf { it > 0 }
        return if (da != null && db != null) abs(da - db) <= da * ALIKE else da == null && db == null && abs(a.seconds - b.seconds) <= a.seconds * ALIKE
    }
}
