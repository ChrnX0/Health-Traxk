package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MotionStretch
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.stillest
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import kotlin.math.roundToInt

/** How much the wrist moved in a night, beside the nights before it. */
internal data class NightMoves(
    val night: NightMotion,
    val quality: MetricQuality,
    /** What is usual for this person, in movements an hour; null with fewer than [PersonalRange.MIN_NIGHTS] nights measured. */
    val usual: IntRange?,
    /** The movements an hour of the [NightLow.SHOWN_NIGHTS] days ending with this one, oldest first; null for a night without them. */
    val recent: List<Int?>,
    /** When the longest time still was; null when the band's file isn't kept any more. */
    val stillest: MotionStretch?,
) {
    /** Compared as it is shown, so a night never reads "above" a limit shown as the same number. */
    val position: PersonalRange.Position?
        get() = usual?.let {
            when {
                night.anHour < it.first -> PersonalRange.Position.BELOW
                night.anHour > it.last -> PersonalRange.Position.ABOVE
                else -> PersonalRange.Position.WITHIN
            }
        }
}

/** Movements an hour, as every screen shows them. */
internal val NightMotion.anHour: Int get() = perHour.roundToInt()

/** [NightMoves] for the night of [day] against each of the days [before] it but for the [unusual] ones. Null when too little of it is on record. Call off the main thread. */
internal fun HealthStore.nightMoves(day: SleepDays.Day<HealthStore.Sleep>, before: List<SleepDays.Day<HealthStore.Sleep>>, unusual: Set<Long>): NightMoves? {
    val (night, quality) = nightMotion(day) ?: return null
    val hourly = before.filter { it.date < day.date && it.date >= day.date.minusDays(PersonalRange.WINDOW_DAYS.toLong()) }
        .mapNotNull { earlier -> nightMotion(earlier)?.let { (motion, _) -> earlier.date to motion } }.toMap()
    return NightMoves(
        night,
        quality,
        PersonalRange.wholeBefore(hourly.map { (date, motion) -> Reading(date.toEpochDay(), motion.perHour) }, day.date.toEpochDay(), unusual),
        (NightLow.SHOWN_NIGHTS - 1 downTo 1).map { hourly[day.date.minusDays(it.toLong())]?.anHour } + night.anHour,
        day.stretches.mapNotNull { motionStretches(it.start, it.end).stillest(it.start, it.end) }.maxByOrNull { it.seconds },
    )
}

/**
 * How the wrist moved in the night of [day], in all the stretches it was slept in, and how much of them is on record. Null when that is
 * too little to go by, for a night brought in from another app and on a day with only naps.
 */
internal fun HealthStore.nightMotion(day: SleepDays.Day<HealthStore.Sleep>): Pair<NightMotion, MetricQuality>? {
    if (day.main.imported) return null
    val stretches = day.stretches
    val night = stretches.mapNotNull(::motionOf).reduceOrNull(NightMotion::plus) ?: return null
    return (night to NightMotion.quality(night.seconds, stretches.sumOf { it.end - it.start })).takeIf { (_, quality) -> quality.usable }
}

/** The movement of one [sleep]: between the times the user gave it while the band's file is kept, and as the band told it without. */
private fun HealthStore.motionOf(sleep: HealthStore.Sleep): NightMotion? =
    sleep.recorded?.let { NightMotion.compute(motionStretches(sleep.start, sleep.end), sleep.start, sleep.end) }
        ?: motion(sleep.start, sleep.end).map { it.night }.reduceOrNull(NightMotion::plus)
