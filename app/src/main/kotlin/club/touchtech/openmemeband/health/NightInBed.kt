package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.TimeInBed
import club.touchtech.openmemeband.protocol.activity.usualOf
import java.time.LocalDate

/** How long sleep took to come on a night, and how much of the time in bed it filled, beside what is usual for this person. */
internal data class NightInBed(
    val night: TimeInBed,
    /** How much of the time in bed has heart readings. Null with too few of them to judge by: the times are the band's own. */
    val quality: MetricQuality?,
    /** Minutes and percent; null with less than a week of nights to go by. */
    val usualUntilAsleep: Int?,
    val usualEfficiency: Int?,
)

/** How many days before a night say what is usual. */
private const val USUAL_DAYS = 28L

/** [NightInBed] for the night [sleep] that ended on [date], against the one of each day [before] it. Null when nobody knows when they lay down. */
internal fun HealthStore.nightInBed(date: LocalDate, sleep: HealthStore.Sleep, before: List<Pair<LocalDate, HealthStore.Sleep>>): NightInBed? {
    val night = sleep.timeInBed ?: return null
    val earlier = before.filter { (day, _) -> day < date && day >= date.minusDays(USUAL_DAYS) }.mapNotNull { (_, s) -> s.timeInBed }
    return NightInBed(
        night,
        MetricQuality.ofReadings(minuteHeartRates(night.lay, night.up).map { it.first }, night.lay, night.up).takeIf { it.usable },
        usualOf(earlier.map { it.untilAsleep }),
        usualOf(earlier.mapNotNull { it.efficiency }),
    )
}
