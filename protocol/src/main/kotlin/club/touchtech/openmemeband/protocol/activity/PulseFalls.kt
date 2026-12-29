package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/**
 * How far the heart rate came down each time the effort let up during a workout: between sets, at a red light, at the top of a climb.
 * It takes a reading every few seconds, as the band makes in a workout. The one a minute of the rest of the day doesn't say when in its
 * minute it was made, and half a minute more or less changes a fall by more than two workouts differ.
 *
 * The turns and the least fall are choices of this app.
 */
public data class PulseFalls(
    /** Oldest first. */
    public val rests: List<Rest>,
    /** How much of the workout was read closely enough to find a rest in it. */
    public val quality: MetricQuality,
) {
    /**
     * One rest, by the minute in which the heart rate fell the most: from [at] (Unix s) on. It isn't the first minute, because the heart
     * rate often goes on rising after a set, or takes a while to begin to settle.
     */
    public data class Rest(public val at: Long, public val fromBpm: Int, public val toBpm: Int) {
        public val drop: Int get() = fromBpm - toBpm
    }

    /** The one in the middle, which a short rest or an odd one doesn't move. Null with fewer than [MIN_RESTS]. */
    public val usual: PulseDrop?
        get() = rests.takeIf { it.size >= MIN_RESTS }?.let { r -> PulseDrop(middle(r.map(Rest::drop)), middle(r.map(Rest::fromBpm)), inRests = true) }

    public val biggest: Rest? get() = rests.maxByOrNull { it.drop }

    private fun middle(values: List<Int>) = DayRibbon.median(values.map(Int::toDouble)).roundToInt()

    public companion object {
        public const val MIN_RESTS: Int = 4

        private const val MINUTE_S = 60

        /** How many beats up or down make a turn, and how many a rest takes in its minute. */
        private const val TURN_BPM = 10
        private const val LEAST_BPM = 10

        /** From the [rates] of a workout between [from] and [to] (Unix s). Null when too little of it was read closely. */
        public fun of(rates: HeartRates, from: Long, to: Long): PulseFalls? {
            if (to <= from) return null
            val stretches = rates.stretches(from, to)
            if (stretches.none { it.seconds >= MINUTE_S }) return null
            val rests = stretches.flatMap(::rests)
            return MetricQuality.of((stretches.sumOf { it.seconds } * 100 / (to - from)).toInt(), rests.size, minimum = 0)
                .takeIf { it.usable }?.let { PulseFalls(rests, it) }
        }

        private fun rests(s: HeartRates.Stretch): List<Rest> {
            val found = mutableListOf<Rest>()
            var falling = false
            var high = 0
            var low = 0
            for (i in s.bpm.indices) {
                if (falling) {
                    if (s.bpm[i] <= s.bpm[low]) low = i
                    if (s.bpm[i] - s.bpm[low] < TURN_BPM) continue
                    steepest(s, high, low)?.let(found::add)
                    falling = false
                    high = i
                } else {
                    if (s.bpm[i] >= s.bpm[high]) high = i
                    if (s.bpm[high] - s.bpm[i] < TURN_BPM) continue
                    falling = true
                    low = i
                }
            }
            if (falling) steepest(s, high, s.bpm.lastIndex)?.let(found::add)
            return found
        }

        /** The minute in which the heart rate fell the most between two places of [s]; null without a whole one, or with too small a fall. */
        private fun steepest(s: HeartRates.Stretch, from: Int, to: Int): Rest? {
            // Right after a hole nothing says how high the fall began.
            if (s.times[from] - s.times[0] < HeartRates.MAX_GAP_S) return null
            var best: Rest? = null
            var later = from
            for (i in from..to) {
                val minute = s.times[i] + MINUTE_S
                if (minute > s.times[to]) break
                while (s.times[later] < minute) later++
                val end = if (minute - s.times[later - 1] < s.times[later] - minute) later - 1 else later
                val rest = Rest(s.times[i], s.bpm[i], s.bpm[end])
                if (rest.drop >= LEAST_BPM && rest.drop > (best?.drop ?: 0)) best = rest
            }
            return best
        }
    }
}
