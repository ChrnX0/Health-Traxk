package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.NightHeart
import club.touchtech.openmemeband.protocol.activity.SleepReading
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.LocalDate

/** The lowest heart rate of a night beside those of the nights before it. */
internal data class NightLow(
    val heart: NightHeart,
    val quality: MetricQuality,
    /** What is usual for this person; null with fewer than [PersonalRange.MIN_NIGHTS] nights measured. */
    val usual: PersonalRange?,
    /** The lows of the [SHOWN_NIGHTS] days ending with this one, oldest first; null for a night without one. */
    val recent: List<Int?>,
) {
    val position: PersonalRange.Position? get() = usual?.position(heart.lowest.toDouble())

    companion object {
        const val SHOWN_NIGHTS = 14
    }
}

/**
 * [NightLow] for the night [sleep] that ended on [date], against the main sleep of each day [before] it but for the [unusual] days. Every night is read from the all-day minutes, tonight too:
 * a sleep file measures more often and finds a lower low, so mixing the two would look like a change in the body.
 * Null when the minutes hold too little of the night. Call off the main thread.
 */
internal fun HealthStore.nightLow(date: LocalDate, sleep: HealthStore.Sleep, before: List<Pair<LocalDate, HealthStore.Sleep>>, unusual: Set<Long>): NightLow? {
    val tonight = minutesOf(sleep)
    val heart = nightHeart(sleep.start, tonight) ?: return null
    val lows = before.filter { (day, s) -> !s.nap && day < date && day >= date.minusDays(PersonalRange.WINDOW_DAYS.toLong()) }
        .mapNotNull { (day, s) -> lowestOf(s)?.let { day to it } }.toMap()
    return NightLow(
        heart,
        MetricQuality.ofReadings(tonight.map { it.time }, sleep.start, sleep.end),
        PersonalRange.before(NightMetric.RESTING_HR, lows.map { (day, low) -> Reading(day.toEpochDay(), low.toDouble()) }, date.toEpochDay(), unusual = unusual),
        (NightLow.SHOWN_NIGHTS - 1 downTo 1).map { lows[date.minusDays(it.toLong())] } + heart.lowest,
    )
}

/** The lowest heart rate of the night [sleep], as [nightLow] has it. Null when the minutes hold too little of it. */
internal fun HealthStore.lowestOf(sleep: HealthStore.Sleep): Int? = NightHeart.compute(minutesOf(sleep), emptyList())?.lowest

private fun HealthStore.minutesOf(sleep: HealthStore.Sleep) = minuteHeartRates(sleep.start, sleep.end).map { (at, hr) -> SleepReading(at, hr) }
