package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The average pulse of each quarter of an hour that has one, by the day and the hour of the clock, as [DayLevel] asks for it.
 *
 * Walking raises the pulse, so the average of all the minutes of a day tells how much was walked in it too. On 3,133 days of 47 people, twice the steps
 * raised it by 1.3 beats a minute at the end of the day, and that of the minutes of [still] by 0.6: docs/motor-de-descobertas.md.
 */
public object PulseQuarters {
    /** The whole minutes without a step after which the pulse is that of rest, as in Mishra et al. 2020 (doi 10.1038/s41551-020-00640-6). */
    public const val STILL_MIN: Int = 12

    /** After a workout the pulse takes longer to come down. */
    public const val RESTED_MIN: Int = 60

    /**
     * Of the [rates] while awake, [STILL_MIN] minutes or more after the last of the [steps] and [RESTED_MIN] after a workout. [steps] has when
     * each minute with a step began, oldest first; those of the minutes before the first of the [rates] count too.
     */
    public fun still(rates: HeartRates, steps: LongArray, sleeps: List<Span>, workouts: List<Span>, zone: ZoneId): Map<LocalDate, Map<Int, List<Double>>> =
        of(rates, steps, sleeps + workouts.map { Span(it.start, it.end + RESTED_MIN * 60) }, zone)

    /** Of all the [rates] but those of a workout, asleep and awake: what the line of a common day is made of. */
    public fun all(rates: HeartRates, workouts: List<Span>, zone: ZoneId): Map<LocalDate, Map<Int, List<Double>>> = of(rates, LongArray(0), workouts, zone)

    /** Six weeks of a reading a minute are gone through once, in order. */
    private fun of(rates: HeartRates, steps: LongArray, out: List<Span>, zone: ZoneId): Map<LocalDate, Map<Int, List<Double>>> {
        val days = LinkedHashMap<LocalDate, LinkedHashMap<Int, MutableList<Double>>>()
        val left = out.sortedBy { it.start }
        var begun = 0
        var leftUntil = Long.MIN_VALUE
        var step = 0
        var stillFrom = Long.MIN_VALUE
        var quarter = Long.MIN_VALUE
        var sum = 0L
        var count = 0
        fun close() {
            if (count == 0) return
            val at = Instant.ofEpochSecond(quarter * QUARTER_S).atZone(zone)
            days.getOrPut(at.toLocalDate()) { LinkedHashMap() }.getOrPut(at.hour) { ArrayList(4) } += sum.toDouble() / count
            sum = 0
            count = 0
        }
        for (i in 0 until rates.size) {
            val time = rates.times[i]
            while (begun < left.size && left[begun].start <= time) leftUntil = maxOf(leftUntil, left[begun++].end)
            // The minute of the last step is not over until the next one begins.
            while (step < steps.size && steps[step] <= time) stillFrom = steps[step++] + (1 + STILL_MIN) * 60
            if (time < leftUntil || time < stillFrom) continue
            if (time / QUARTER_S != quarter) {
                close()
                quarter = time / QUARTER_S
            }
            sum += rates.bpm[i]
            count++
        }
        close()
        return days
    }

    private const val QUARTER_S = 900L
}
