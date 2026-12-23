package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import java.time.LocalDate
import java.time.ZoneId

/**
 * How well the night that ended on [date] was measured for [metric]. Null for a number the band sends already
 * worked out, since what went into it is unknown.
 */
internal fun HealthStore.nightQuality(metric: NightMetric, date: LocalDate, zone: ZoneId): MetricQuality? {
    val from = date.atStartOfDay(zone).toEpochSecond()
    val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
    return when (metric) {
        NightMetric.HRV -> hrv(from, to).lastOrNull { it.end in from until to }?.let(::hrvQuality)
        NightMetric.BREATHING -> breathing(from, to).lastOrNull { it.end in from until to }?.let(::breathingQuality)
        NightMetric.RESTING_HR, NightMetric.SPO2, NightMetric.SLEEP_MINUTES -> null
    }
}

/** The share of the night's stretches with beats that were clean enough to count. */
internal fun hrvQuality(night: HealthStore.Hrv): MetricQuality =
    MetricQuality.of(if (night.windows > 0) night.used * 100 / night.windows else 0, night.used, minimum = 1)

/** The share of the night still for long enough to count breaths in. Null when versions before schema 12 measured it, and didn't say. */
internal fun breathingQuality(night: HealthStore.Breathing): MetricQuality? =
    night.seconds?.let { NightBreathing.quality(it, night.start, night.end) }
