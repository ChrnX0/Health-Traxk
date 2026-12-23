package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.max

/**
 * A workout's active calories along the way, from what the band counts every second. There is one only when those
 * seconds add up to the total in the band's own summary: each file proves that they are what they look like.
 */
public data class WorkoutCalories(
    /** How long each of [rates] is, in seconds. */
    val stretchS: Int,
    /** Calories a minute in each stretch from the start; null where less than half of it was recorded, as in a pause. */
    val rates: List<Double?>,
    /** Calories a minute over all the time recorded. */
    val perMinute: Double,
    /** Which of [rates] is the highest. */
    val peak: Int,
) {
    public companion object {
        /** Longer workouts are told in longer stretches, so that the bars still fit a phone. */
        private const val MAX_STRETCHES = 60
        private val STRETCHES_S = listOf(60, 120, 300, 600)

        /** The summary rounds, and a second can be lost at a pause. */
        private const val OFF_KCAL = 3.0
        private const val OFF_SHARE = 0.05
        private const val DAY_S = 86_400

        public fun of(details: WorkoutDetails, start: Long, activeKcal: Int?): WorkoutCalories? {
            if (activeKcal == null || activeKcal <= 0) return null
            val burnt = details.segments.flatten().mapNotNull { s -> s.kcal?.let { s.time - start to it } }.filter { (at, _) -> at in 0 until DAY_S }
            if (burnt.isEmpty() || abs(burnt.sumOf { it.second } - activeKcal) > max(OFF_KCAL, activeKcal * OFF_SHARE)) return null
            val length = burnt.maxOf { it.first } + 1
            val stretch = STRETCHES_S.firstOrNull { length <= it * MAX_STRETCHES } ?: STRETCHES_S.last()
            val parts = burnt.groupBy({ (it.first / stretch).toInt() }, { it.second })
            val rates = List(parts.keys.max() + 1) { i -> parts[i]?.takeIf { it.size * 2 >= stretch }?.let(::perMinute) }.dropLastWhile { it == null }
            if (rates.isEmpty()) return null
            return WorkoutCalories(stretch, rates, perMinute(burnt.map { it.second }), rates.indices.maxBy { rates[it] ?: 0.0 })
        }

        private fun perMinute(seconds: List<Int>): Double = seconds.sum() * 60.0 / seconds.size
    }
}

/** The active calories a minute of the user's own last workouts like one, to hold it against. */
public data class UsualCalories(val perMinute: Double, val workouts: Int) {
    public companion object {
        /** From the active calories and the seconds of each of the [others]; null with too few of them to call anything usual. */
        public fun of(others: List<Pair<Double, Double>>): UsualCalories? = others.filter { (kcal, seconds) -> kcal > 0 && seconds > 0 }
            .takeIf { it.size >= WorkoutStory.MIN_OTHERS }
            ?.let { known -> UsualCalories(DayRibbon.median(known.map { (kcal, seconds) -> kcal * 60 / seconds }), known.size) }
    }
}
