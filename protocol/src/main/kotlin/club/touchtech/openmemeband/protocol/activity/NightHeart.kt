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
            val (at, rate) = lowestStretch(asleep) ?: return null
            val awake = day.filter { it.value > 0 }
            return NightHeart(Math.round(rate).toInt(), at, hourlyAverage(asleep), if (hours(awake) >= MIN_DAY_HOURS) hourlyAverage(awake) else null)
        }

        private fun hours(readings: List<SleepReading>) = readings.distinctBy { it.time / HOUR_S }.size

        /** Every hour weighs the same: the band measures more often when the user moves, which would tilt a plain average. */
        private fun hourlyAverage(readings: List<SleepReading>) =
            readings.groupBy { it.time / HOUR_S }.values.map { hour -> hour.map { it.value }.average() }.average()

        /**
         * The lowest median of neighbouring readings: those of five minutes, or [MIN_READINGS] when the band measured less often.
         * A median, so one odd low reading never makes the low.
         */
        private fun lowestStretch(sorted: List<SleepReading>): Pair<Long, Double>? {
            var end = 0
            var best: Pair<Long, Double>? = null
            for (start in sorted.indices) {
                while (end < sorted.size && sorted[end].time < sorted[start].time + STRETCH_S) end++
                val stretch = sorted.subList(start, minOf(maxOf(end, start + MIN_READINGS), sorted.size))
                if (stretch.size < MIN_READINGS || stretch.last().time - stretch.first().time > MAX_SPAN_S) continue
                val values = stretch.map { it.value }.sorted()
                val median = (values[(values.size - 1) / 2] + values[values.size / 2]) / 2.0
                if (best == null || median < best.second) best = (stretch.first().time + stretch.last().time) / 2 to median
            }
            return best
        }
    }
}
