package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MotionStretch
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.stillest
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.LocalDate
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
    val nights = nightMotions(before.filter { it.date < day.date && it.date >= day.date.minusDays(PersonalRange.WINDOW_DAYS.toLong()) } + day)
    val (night, quality) = nights[day.date] ?: return null
    val hourly = (nights - day.date).mapValues { (_, motion) -> motion.first }
    return NightMoves(
        night,
        quality,
        PersonalRange.wholeBefore(hourly.map { (date, motion) -> Reading(date.toEpochDay(), motion.perHour) }, day.date.toEpochDay(), unusual),
        (NightLow.SHOWN_NIGHTS - 1 downTo 1).map { hourly[day.date.minusDays(it.toLong())]?.anHour } + night.anHour,
        day.stretches.mapNotNull { motionStretches(it.start, it.end).stillest(it.start, it.end) }.maxByOrNull { it.seconds },
    )
}

/**
 * How the wrist moved in the night of each of [days], in all the stretches it was slept in, and how much of them is on record. A day is left
 * out when that is too little to go by, when its night was brought in from another app and when it has only naps. All are read at once.
 */
internal fun HealthStore.nightMotions(days: Collection<SleepDays.Day<HealthStore.Sleep>>): Map<LocalDate, Pair<NightMotion, MetricQuality>> {
    val nights = days.filter { !it.main.imported }.associate { it.date to it.stretches }.filterValues { it.isNotEmpty() }
    if (nights.isEmpty()) return emptyMap()
    val told = motion(nights.values.minOf { it.first().start }, nights.values.maxOf { night -> night.maxOf { it.end } })
    val found = LinkedHashMap<LocalDate, Pair<NightMotion, MetricQuality>>()
    for ((date, stretches) in nights) {
        val night = stretches.mapNotNull { motionOf(it, told) }.reduceOrNull(NightMotion::plus) ?: continue
        val quality = NightMotion.quality(night.seconds, stretches.sumOf { it.end - it.start })
        if (quality.usable) found[date] = night to quality
    }
    return found
}

/** The movement of one [sleep]: between the times the user gave it while the band's file is kept, and as the band [told] it without. */
private fun HealthStore.motionOf(sleep: HealthStore.Sleep, told: List<HealthStore.Motion>): NightMotion? =
    sleep.recorded?.let { NightMotion.compute(motionStretches(sleep.start, sleep.end), sleep.start, sleep.end) }
        ?: told.filter { it.start < sleep.end && it.end > sleep.start }.map { it.night }.reduceOrNull(NightMotion::plus)
