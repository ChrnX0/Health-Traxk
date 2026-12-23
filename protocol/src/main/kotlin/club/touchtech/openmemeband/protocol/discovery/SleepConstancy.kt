package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span
import kotlin.random.Random

/**
 * How alike the days are, minute by minute: the chance of being in the same state, asleep or awake, at the same
 * clock time one day later. This is the Sleep Regularity Index as used by Windred et al. 2024
 * (https://doi.org/10.1093/sleep/zsad253), where the median person scored 81. That study is about large groups;
 * it does not say what a change in one person's score does to that person, and the app must not say so either.
 */
public data class SleepConstancy(
    /** Chance of the same state a day later, in percent. */
    val samePercent: Estimate,
    /** Pairs of days in a row that were compared. */
    val pairs: Int,
) {
    /** The published scale: 100 for identical days, 0 for pure chance, below 0 for opposite days. */
    val index: Double get() = 2 * samePercent.value - 100

    /** A recorded sleep in Unix seconds; [awake] are the stretches inside it spent awake. */
    public data class Sleep(
        val start: Long,
        val end: Long,
        val tzOffsetSeconds: Int,
        val nap: Boolean = false,
        val awake: List<Span> = emptyList(),
    )

    public companion object {
        public const val MIN_PAIRS: Int = 7
        private const val DAY = 86_400L
        private const val NOON = 43_200L
        private const val MINUTES = 1440
        private const val RUN = 3
        private const val DRAWS = 1000

        /**
         * Days run from noon to noon. One without a main sleep is unknown, not a day awake: the band may have
         * been in a drawer. Null with fewer than [MIN_PAIRS] pairs of known days in a row.
         */
        public fun of(sleeps: List<Sleep>): SleepConstancy? {
            val days = sleeps.filter { !it.nap && it.end > it.start }
                .associateBy({ Math.floorDiv((it.start + it.end) / 2 + it.tzOffsetSeconds - NOON, DAY) }, { it.tzOffsetSeconds })
                .toSortedMap()
            val compared = days.keys.filter { it + 1 in days }
            if (compared.size < MIN_PAIRS) return null
            val asleep = days.mapValues { (day, offset) -> minutes(day * DAY + NOON - offset, sleeps) }
            val same = compared.map { day ->
                val today = asleep.getValue(day)
                val next = asleep.getValue(day + 1)
                100.0 * (0 until MINUTES).count { today[it] == next[it] } / MINUTES
            }.toDoubleArray()
            val random = Random(same.size)
            val draws = DoubleArray(DRAWS) { redraw(same, RUN, random).average() }.apply { sort() }
            val nights = compared.flatMapTo(HashSet()) { listOf(it, it + 1) }.size
            val value = same.average()
            return SleepConstancy(
                Estimate(value, minOf(value, quantile(draws, 0.025)), maxOf(value, quantile(draws, 0.975)), nights),
                compared.size,
            )
        }

        private fun minutes(from: Long, sleeps: List<Sleep>): BooleanArray {
            val out = BooleanArray(MINUTES)
            fun mark(start: Long, end: Long, asleep: Boolean) {
                // A minute belongs to the state it begins in.
                val first = Math.floorDiv(start - from + 59, 60L).coerceIn(0, MINUTES.toLong()).toInt()
                val last = Math.floorDiv(end - from + 59, 60L).coerceIn(0, MINUTES.toLong()).toInt()
                for (i in first until last) out[i] = asleep
            }
            val near = sleeps.filter { it.start < from + DAY && it.end > from }
            near.forEach { mark(it.start, it.end, true) }
            near.forEach { sleep -> sleep.awake.forEach { mark(maxOf(it.start, sleep.start), minOf(it.end, sleep.end), false) } }
            return out
        }
    }
}
