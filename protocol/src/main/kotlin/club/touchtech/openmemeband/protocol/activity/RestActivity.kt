package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * How rest and activity follow one another from day to day, by the movement of the wrist: the classic measures of
 * actigraphy (van Someren et al. 1999, https://doi.org/10.3109/07420529908998724; Gonçalves et al. 2014,
 * https://doi.org/10.1016/j.slsci.2014.09.013). They are ratios and hours, so the unit of the movement doesn't matter. They
 * describe a routine and are not a diagnosis.
 */
public data class RestActivity(
    /** Interdaily stability: how much the days are alike, from 0 (nothing in common) to 1 (each like the other). */
    val stability: Double,
    /** Intradaily variability: how often rest and activity take turns. Near 0 for one long wave a day, about 2 for pure chance. */
    val variability: Double,
    /** Relative amplitude: how far apart the most active hours and the stillest are, from 0 to 1. */
    val amplitude: Double,
    /** When the five stillest hours of the average day begin, and the ten most active. */
    val restStart: LocalTime,
    val activeStart: LocalTime,
    /** The average movement a minute in them. */
    val restMovement: Int,
    val activeMovement: Int,
    /** Whole days it was made from. */
    val days: Int,
    val quality: MetricQuality,
) {
    public companion object {
        /** Two weeks, as van Someren 2007 advises; that study needed more than seven days (https://doi.org/10.1111/j.1365-2869.2007.00592.x). */
        public const val LOOK_BACK_DAYS: Int = 14
        public const val MIN_DAYS: Int = 8

        /** Hours known that make a day whole. This app's choice: it leaves room for the charger. */
        public const val WHOLE_DAY_HOURS: Int = 20

        /** The same for the stillest and the most active hours: two of the ten may always be spent on the charger. */
        private const val KNOWN_PERCENT = 80

        private const val DAY = 24 * 60
        private const val REST = 5 * 60
        private const val ACTIVE = 10 * 60

        /** From what was [measured] between [first] and [last], by the clock of [zone]. Null with too few whole days. */
        public fun of(measured: List<LightMovement.Minute>, first: LocalDate, last: LocalDate, zone: ZoneId): RestActivity? {
            val days = List(ChronoUnit.DAYS.between(first, last).toInt() + 1) { OneDay() }
            for (minute in measured) {
                val at = Instant.ofEpochSecond(minute.time).atZone(zone)
                days.getOrNull(ChronoUnit.DAYS.between(first, at.toLocalDate()).toInt())?.add(at.hour * 60 + at.minute, minute.movement)
            }
            val whole = days.filter { it.known >= WHOLE_DAY_HOURS }
            if (whole.size < MIN_DAYS) return null

            val hours = whole.flatMap { it.hours }.filterNotNull()
            val mean = hours.average()
            val spread = hours.sumOf { square(it - mean) }
            if (spread == 0.0) return null
            val between = (0 until 24).sumOf { h ->
                val same = whole.mapNotNull { it.hours[h] }
                if (same.isEmpty()) 0.0 else same.size * square(same.average() - mean)
            }
            // From one hour to the next, also over midnight. A day that isn't whole breaks the chain.
            val steps = days.flatMap { day -> if (day in whole) day.hours else listOf(null) }
                .zipWithNext { a, b -> if (a == null || b == null) null else square(b - a) }.filterNotNull()

            val average = (0 until DAY).map { m -> whole.sumOf { it.count(m) }.let { n -> if (n == 0) null else whole.sumOf { it.sum(m) } / n.toDouble() } }
            val rest = windows(average, REST).minByOrNull { it.second } ?: return null
            val active = windows(average, ACTIVE).maxByOrNull { it.second } ?: return null
            return RestActivity(
                stability = between / spread,
                variability = steps.average() / (spread / hours.size),
                amplitude = (active.second - rest.second) / (active.second + rest.second),
                restStart = LocalTime.of(rest.first / 60, rest.first % 60),
                activeStart = LocalTime.of(active.first / 60, active.first % 60),
                restMovement = rest.second.roundToInt(),
                activeMovement = active.second.roundToInt(),
                days = whole.size,
                quality = MetricQuality.ofDays(whole.size, LOOK_BACK_DAYS, MIN_DAYS),
            )
        }

        /**
         * The average of each stretch of [length] minutes of the day, by the minute it begins at, round midnight. Only of those
         * that begin with the band on, and with [KNOWN_PERCENT] of it known.
         */
        private fun windows(average: List<Double?>, length: Int): List<Pair<Int, Double>> {
            val sums = DoubleArray(DAY + length + 1)
            val known = IntArray(DAY + length + 1)
            for (i in 0 until DAY + length) {
                val value = average[i % DAY]
                sums[i + 1] = sums[i] + (value ?: 0.0)
                known[i + 1] = known[i] + if (value == null) 0 else 1
            }
            return (0 until DAY).mapNotNull { start ->
                val n = known[start + length] - known[start]
                if (average[start] == null || n * 100 < length * KNOWN_PERCENT) null else start to (sums[start + length] - sums[start]) / n
            }
        }

        private fun square(x: Double) = x * x
    }

    /** The movement of one day by the minute of the clock. An hour set back has two readings for each. */
    private class OneDay {
        private val sums = IntArray(DAY)
        private val counts = IntArray(DAY)

        fun add(minute: Int, movement: Int) {
            sums[minute] += movement
            counts[minute]++
        }

        /** The average of each hour, null with too little of it measured. */
        val hours: List<Double?> by lazy {
            List(24) { h ->
                val minutes = h * 60 until (h + 1) * 60
                val n = minutes.sumOf { counts[it] }
                if (n < LightMovement.MIN_HOUR_MINUTES) null else minutes.sumOf { sums[it] } / n.toDouble()
            }
        }
        val known: Int get() = hours.count { it != null }

        fun count(minute: Int) = if (hours[minute / 60] == null) 0 else counts[minute]
        fun sum(minute: Int) = if (hours[minute / 60] == null) 0 else sums[minute]
    }
}
