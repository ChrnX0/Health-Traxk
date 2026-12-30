package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp

/**
 * A day of pulse in pieces of five minutes of the clock, beside the range that is usual at each of those times:
 * what the line of Today is drawn from. Days of 23 or 25 hours are read as their first 24.
 */
public object DayLine {
    public const val STEPS: Int = 288
    private const val STEP = 300L

    /** Days with a reading around a time before that time has a usual range. */
    private const val MIN_DAYS = 7

    /** The middle of the pulses of one day around a time: from a quarter of an hour before to half an hour after. */
    private const val BEFORE = 3
    private const val AFTER = 6

    /** Low and high of the usual at each five minutes, NaN where too few days say. */
    public class Usual(public val low: FloatArray, public val high: FloatArray)

    /** The pulse of each five minutes of [date], NaN where nothing was read. */
    public fun of(date: LocalDate, zone: ZoneId, pulses: HeartRates): FloatArray {
        val start = LocalDayWindow.bounds(date, zone).first
        val sums = FloatArray(STEPS)
        val counts = IntArray(STEPS)
        var i = pulses.placeOf(start)
        while (i < pulses.size && pulses.times[i] < start + STEPS * STEP) {
            val at = ((pulses.times[i] - start) / STEP).toInt()
            if (pulses.bpm[i] > 0) {
                sums[at] += pulses.bpm[i]
                counts[at]++
            }
            i++
        }
        return FloatArray(STEPS) { if (counts[it] == 0) Float.NaN else sums[it] / counts[it] }
    }

    /**
     * How many empty pieces in a row are only the rhythm of the measuring, and not a silence: a band that measures
     * every ten minutes leaves one piece empty between readings. Told by the middle of the steps of this very day,
     * and never more than half an hour.
     */
    public fun rhythm(pulse: FloatArray): Int {
        val read = pulse.indices.filter { !pulse[it].isNaN() }
        val steps = read.zipWithNext { a, b -> b - a }.sorted()
        return if (steps.isEmpty()) 0 else (steps[steps.size / 2] - 1).coerceIn(0, 6)
    }

    /**
     * The range that holds most days at each time (the 20th to the 80th of a hundred), from [days] of [history]
     * without the [unusual] ones (epoch days), smoothed so that the band has no teeth.
     */
    public fun usual(days: List<LocalDate>, zone: ZoneId, history: HeartRates, unusual: Set<Long> = emptySet()): Usual {
        val ordinary = PersonalRange.ordinaryDays(days.mapTo(HashSet()) { it.toEpochDay() }, unusual)
        val read = days.filter { it.toEpochDay() in ordinary }.map { of(it, zone, history) }
        val low = FloatArray(STEPS) { Float.NaN }
        val high = FloatArray(STEPS) { Float.NaN }
        // Every third piece is worked out and stands for the two after it: the band is smoothed anyway.
        for (at in 0 until STEPS step 3) {
            val values = read.mapNotNull { day ->
                var sum = 0f
                var count = 0
                for (j in maxOf(0, at - BEFORE) until minOf(STEPS, at + AFTER)) {
                    if (!day[j].isNaN()) {
                        sum += day[j]
                        count++
                    }
                }
                if (count == 0) null else sum / count
            }.sorted()
            if (values.size < MIN_DAYS) continue
            for (j in at until minOf(STEPS, at + 3)) {
                low[j] = quantile(values, 0.2f)
                high[j] = quantile(values, 0.8f)
            }
        }
        return Usual(smooth(low, 7f), smooth(high, 7f))
    }

    private fun quantile(sorted: List<Float>, share: Float): Float {
        val at = share * (sorted.size - 1)
        val under = at.toInt()
        val over = minOf(under + 1, sorted.size - 1)
        return sorted[under] + (sorted[over] - sorted[under]) * (at - under)
    }

    /** A bell of [sigma] pieces over the known values; a gap stays a gap. */
    public fun smooth(values: FloatArray, sigma: Float): FloatArray {
        val reach = (sigma * 3).toInt()
        val bell = FloatArray(reach + 1) { exp(-(it * it) / (2 * sigma * sigma)) }
        return FloatArray(values.size) { i ->
            if (values[i].isNaN()) return@FloatArray Float.NaN
            var sum = 0f
            var weight = 0f
            for (j in maxOf(0, i - reach)..minOf(values.size - 1, i + reach)) {
                val w = bell[if (j > i) j - i else i - j]
                if (!values[j].isNaN()) {
                    sum += values[j] * w
                    weight += w
                }
            }
            sum / weight
        }
    }
}
