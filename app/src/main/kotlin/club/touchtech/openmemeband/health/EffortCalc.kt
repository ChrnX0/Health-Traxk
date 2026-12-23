package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.DayEffort
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.SportZones
import java.time.LocalDate
import java.time.ZoneId

/** One day's effort, the days before it and what to aim for. */
internal data class EffortDay(
    val date: LocalDate,
    /** Null before the day has begun. */
    val effort: DayEffort?,
    /** The [SHOWN_DAYS] days ending with [date], oldest first; null for one that wasn't measured. */
    val recent: List<DayEffort?>,
    val target: DayEffort.Target?,
    /** Days measured long enough towards the [DayEffort.MIN_TARGET_DAYS] the target needs. */
    val validDays: Int,
) {
    companion object {
        const val SHOWN_DAYS = 14
    }
}

/** Reads what [DayEffort] needs from the store. Call off the main thread. */
internal object EffortCalc {
    /** The zones for [sport]: the user's own, else by the share of the highest heart rate. */
    fun limits(context: Context, maxHeartRate: Int?, sport: Int, at: Long): List<Int>? =
        SportZones.inForce(SportZonesStore.all(context), sport, at)?.limits ?: maxHeartRate?.let(SportZones::fromMax)?.takeIf(SportZones::valid)

    /** The [DayEffort.TARGET_DAYS] days before [date], oldest first, all in the same zones: a change of zones would look like a change of effort. */
    fun before(store: HealthStore, date: LocalDate, zone: ZoneId, limits: List<Int>): List<DayEffort?> =
        efforts(store, date.minusDays(DayEffort.TARGET_DAYS.toLong()), date.minusDays(1), zone, limits, Long.MAX_VALUE)

    /** [date] itself, up to [now], against the days [before] it. */
    fun day(store: HealthStore, date: LocalDate, zone: ZoneId, limits: List<Int>, before: List<DayEffort?>, level: Readiness.Level?, now: Long): EffortDay {
        val effort = efforts(store, date, date, zone, limits, now).single()
        return EffortDay(
            date,
            effort,
            (before.takeLast(EffortDay.SHOWN_DAYS - 1) + effort).map { e -> e?.takeIf { it.quality.usable } },
            DayEffort.target(before.filterNotNull(), level),
            before.count { it != null && it.measuredSeconds >= DayEffort.VALID_DAY_SECONDS },
        )
    }

    /**
     * What each day from [first] to [last] came to, all in the same zones. Only the ones measured long enough to be held against each other.
     * Read a month at a time: every reading of a year is a lot to hold.
     */
    fun byDay(store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId, limits: List<Int>): Map<LocalDate, Int> =
        generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.chunked(DayEffort.TARGET_DAYS)
            .flatMap { days -> days.zip(efforts(store, days.first(), days.last(), zone, limits, Long.MAX_VALUE)) }
            .mapNotNull { (day, effort) -> effort?.takeIf { it.measuredSeconds >= DayEffort.VALID_DAY_SECONDS }?.let { day to it.points } }.toMap()

    private fun efforts(store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId, limits: List<Int>, now: Long): List<DayEffort?> {
        fun start(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        val to = start(last.plusDays(1))
        val readings = (store.minuteHeartRates(start(first), to) + store.workoutHeartRates(start(first), to))
            .map { (at, hr) -> DayEffort.Reading(at, hr) }.sortedBy { it.time }
        var next = 0
        return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.map { d ->
            val end = start(d.plusDays(1))
            val from = next
            while (next < readings.size && readings[next].time < end) next++
            DayEffort.of(readings.subList(from, next), limits, start(d), minOf(end, now))
        }.toList()
    }
}
