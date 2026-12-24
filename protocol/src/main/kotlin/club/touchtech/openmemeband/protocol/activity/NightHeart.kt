package club.touchtech.openmemeband.protocol.activity

/**
 * What the heart did over one night: the lowest rate it settled at and when, and how far the night's average fell below
 * the waking hours before it.
 */
public data class NightHeart(
    /** The lowest rate held for about five minutes, not a single low reading. */
    val lowest: Int,
    /** The middle of that stretch, Unix s. */
    val lowestAt: Long,
    val nightAverage: Double,
    /** Null when the day before has too few readings to compare with. */
    val dayAverage: Double?,
) {
    /** How much lower the night was, in percent of the day's average; negative when it was higher. */
    val dropPercent: Double? get() = dayAverage?.let { (it - nightAverage) / it * 100 }

    public companion object {
        private const val STRETCH_S = 300L
        private const val HOUR_S = 3600L
        private const val MIN_READINGS = 3
        private const val MAX_SPAN_S = 2 * HOUR_S

        /** Hours that must have a reading before their average stands for the night or for the day. */
        public const val MIN_NIGHT_HOURS: Int = 3
        public const val MIN_DAY_HOURS: Int = 6

        /** How long before falling asleep counts as the day. */
        public const val DAY_S: Long = 16 * HOUR_S

        /**
         * [night] holds the readings of the sleep and [day] those of the waking hours before it, workouts left out:
         * a hard session would otherwise make every night after it look like a bigger drop.
         * Null with readings in fewer than [MIN_NIGHT_HOURS] different hours.
         */
        public fun compute(night: List<SleepReading>, day: List<SleepReading>): NightHeart? {
            val asleep = night.filter { it.value > 0 }.sortedBy { it.time }
            if (hours(asleep) < MIN_NIGHT_HOURS) return null
            val (at, rate) = lowestStretch(HeartRates.of(asleep.map { it.time to it.value })) ?: return null
            val awake = day.filter { it.value > 0 }
            return NightHeart(Math.round(rate).toInt(), at, hourlyAverage(asleep), if (hours(awake) >= MIN_DAY_HOURS) hourlyAverage(awake) else null)
        }

        /** Only the [NightHeart.lowest] that [compute] finds in [night]: what it takes to hold a night against sixty others, or a year of them. */
        public fun lowest(night: HeartRates): Int? {
            val hours = night.times.indices.count { it == 0 || night.times[it] / HOUR_S != night.times[it - 1] / HOUR_S }
            return if (hours < MIN_NIGHT_HOURS) null else lowestStretch(night)?.let { (_, rate) -> Math.round(rate).toInt() }
        }

        private fun hours(readings: List<SleepReading>) = readings.distinctBy { it.time / HOUR_S }.size

        /** Every hour weighs the same: the band measures more often when the user moves, which would tilt a plain average. */
        private fun hourlyAverage(readings: List<SleepReading>) =
            readings.groupBy { it.time / HOUR_S }.values.map { hour -> hour.map { it.value }.average() }.average()

        /**
         * The lowest median of neighbouring readings: those of five minutes, or [MIN_READINGS] when the band measured less often.
         * A median, so one odd low reading never makes the low.
         */
        private fun lowestStretch(night: HeartRates): Pair<Long, Double>? {
            val times = night.times
            var end = 0
            var best: Pair<Long, Double>? = null
            var values = IntArray(8)
            for (start in times.indices) {
                while (end < night.size && times[end] < times[start] + STRETCH_S) end++
                val last = minOf(maxOf(end, start + MIN_READINGS), night.size) - 1
                val count = last - start + 1
                if (count < MIN_READINGS || times[last] - times[start] > MAX_SPAN_S) continue
                if (count > values.size) values = IntArray(2 * count)
                night.bpm.copyInto(values, 0, start, last + 1)
                values.sort(0, count)
                val median = (values[(count - 1) / 2] + values[count / 2]) / 2.0
                if (best == null || median < best.second) best = (times[start] + times[last]) / 2 to median
            }
            return best
        }
    }
}
