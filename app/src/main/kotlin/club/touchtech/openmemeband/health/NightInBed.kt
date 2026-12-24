package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.TimeInBed
import club.touchtech.openmemeband.protocol.activity.usualOf
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.LocalDate
import kotlin.math.roundToInt

/** How long sleep took to come on a night, and how much of the time in bed it filled, beside what is usual for this person. */
internal data class NightInBed(
    val night: TimeInBed,
    /** How much of the time in bed has heart readings. Null with too few of them to judge by: the times are the band's own. */
    val quality: MetricQuality?,
    /** Minutes and percent; null with less than a week of nights to go by. */
    val usualUntilAsleep: Int?,
    val usualEfficiency: Int?,
)

/** [NightInBed] for the night [sleep] that ended on [date], against the one of each day [before] it but for the [unusual] days. Null when nobody knows when they lay down. */
internal fun HealthStore.nightInBed(date: LocalDate, sleep: HealthStore.Sleep, before: List<Pair<LocalDate, HealthStore.Sleep>>, unusual: Set<Long>): NightInBed? {
    val night = sleep.timeInBed ?: return null
    val earlier = before.mapNotNull { (day, s) -> s.timeInBed?.let { day.toEpochDay() to it } }
    // The same nights as for every other number, told by their middle one, which a very long wait hardly moves.
    fun usual(number: (TimeInBed) -> Int?): Int? {
        val nights = earlier.mapNotNull { (day, bed) -> number(bed)?.let { Reading(day, it.toDouble()) } }
        return usualOf(PersonalRange.counted(nights, date.toEpochDay(), unusual).map { it.value.roundToInt() })
    }
    return NightInBed(
        night,
        MetricQuality.ofReadings(minuteHeartRates(night.lay, night.up).map { it.first }, night.lay, night.up).takeIf { it.usable },
        usual { it.untilAsleep },
        usual { it.efficiency },
    )
}
