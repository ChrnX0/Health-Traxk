package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * How far the heart rate falls in a minute in one workout, from about [fromBpm]: in the usual one of its rests, or after its end where it
 * had too few of them. Only what was read to the second is here, because it is what one workout can be held against another by.
 */
public data class PulseDrop(val bpm: Int, val fromBpm: Int, val inRests: Boolean) {
    /** Whether the two tell the same thing: measured the same way, and from about as high, since where a fall begins changes its size. */
    public fun isLike(other: PulseDrop): Boolean = inRests == other.inRests && abs(fromBpm - other.fromBpm) <= NEAR_BPM

    public companion object {
        /** A choice of this app. */
        private const val NEAR_BPM = 10

        public fun of(falls: PulseFalls?, after: HeartRateRecovery?): PulseDrop? =
            falls?.usual ?: after?.oneMinute?.takeIf { it.exact }?.let { PulseDrop(it.bpm, after.endBpm, inRests = false) }
    }
}

/** How far the heart rate falls in a minute in the user's own last workouts like one, to hold it against. */
public data class UsualDrop(val bpm: Int, val workouts: Int) {
    /**
     * Whether [drop] is further from it than the measure varies by itself: measured again in the same person it comes out about a quarter
     * higher or lower (Buchheit 2014, https://doi.org/10.3389/fphys.2014.00073). The five beats are a choice of this app.
     */
    public fun differs(drop: PulseDrop): Boolean = abs(drop.bpm - bpm) >= max(LEAST_BPM, bpm * VARIES)

    public companion object {
        private const val LEAST_BPM = 5.0
        private const val VARIES = 0.25

        /** Null with too few of the [others] like [drop] to call anything usual. */
        public fun of(drop: PulseDrop, others: List<PulseDrop>): UsualDrop? = others.filter(drop::isLike).takeIf { it.size >= WorkoutStory.MIN_OTHERS }
            ?.let { like -> UsualDrop(DayRibbon.median(like.map { it.bpm.toDouble() }).roundToInt(), like.size) }
    }
}
