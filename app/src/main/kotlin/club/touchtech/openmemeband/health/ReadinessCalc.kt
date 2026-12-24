package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * One morning's readiness and what went into it. [score] is null without last night's HRV
 * ([hrvMs]) or what is usual for it; [hrvNights] counts the nights before [date] that tell what is
 * usual, which takes [PersonalRange.MIN_NIGHTS] of them.
 */
data class ReadinessDay(
    val date: LocalDate,
    val score: Readiness.Score?,
    val hrvMs: Double?,
    val hrvUsual: PersonalRange?,
    val hrvNights: Int,
    val sleepScore: Int?,
    val restingHr: Int?,
    val restingUsual: PersonalRange?,
    /** The form zone at the end of the day before, once settled; its form ÷ fitness went into the score. */
    val formZone: FitnessFatigue.Zone?,
    /** The band's recovery time left this morning; only for today, and only used without [formZone]. */
    val recoveryHours: Double?,
) {
    /** Any HRV to speak of: last night's, or nights towards what is usual. */
    val hasHrv: Boolean get() = hrvMs != null || hrvNights > 0
}

/**
 * Works out [ReadinessDay]s from the store, for the Today card and the Trends chart alike, so both
 * show the same number. Call off the main thread.
 */
object ReadinessCalc {
    /**
     * Each day's training load: the band's daily figure, else the sum of that day's workouts.
     * A day the band summed up without a load is a rest day, 0; a day nothing was read on is missing.
     */
    fun dailyLoads(store: HealthStore, zone: ZoneId): Map<LocalDate, Int> {
        val loads = HashMap<LocalDate, Int>()
        store.dayLoads().forEach { (d, load) -> loads[d] = maxOf(loads[d] ?: 0, load ?: 0) }
        store.workoutLoads()
            .groupBy({ Instant.ofEpochSecond(it.first).atZone(zone).toLocalDate() }, { it.second })
            .forEach { (d, l) -> if ((loads[d] ?: 0) == 0) loads[d] = l.sum() }
        return loads
    }

    /**
     * One [ReadinessDay] per date in [days] (ascending). [sleepScores], when given, are the
     * night scores per day the caller already has; otherwise they're worked out here. The same goes for
     * [history], the nights from [PersonalRange.WINDOW_DAYS] before the first of [days] on.
     */
    fun days(
        store: HealthStore,
        days: List<LocalDate>,
        zone: ZoneId,
        loads: Map<LocalDate, Int> = dailyLoads(store, zone),
        sleepScores: Map<LocalDate, NightScore?>? = null,
        now: Instant = Instant.now(),
        history: NightHistory? = null,
    ): List<ReadinessDay> {
        if (days.isEmpty()) return emptyList()
        val first = days.first()
        val last = days.last()
        // The same nights, and the same account of what is usual, as on every other page.
        val nights = history ?: DiscoveryHistory.read(store.context, store, first.minusDays(PersonalRange.WINDOW_DAYS + 1L), last, zone)
        fun hrv(d: LocalDate) = nights.reading(NightMetric.HRV, d.toEpochDay())?.value

        val scores = sleepScores ?: run {
            val sleeps = store.sleeps(first.minusDays(2).atStartOfDay(zone).toEpochSecond(), last.plusDays(1).atStartOfDay(zone).toEpochSecond())
            val slept = sleeps.byDay(zone).associateBy { it.date }
            days.filter { hrv(it) != null }.associateWith { d ->
                slept[d]?.whole { store.stages(it) }?.let { SleepScores.of(it.session, it.stages, sleeps) }
            }
        }

        val form = formZones(loads, days)
        val today = now.atZone(zone).toLocalDate()
        val leftOut = GuidancePrefs.leftOut(store.context)
        val weights = ReadinessFeedbackStore.weights(store.context)

        return days.map { d ->
            val day = d.toEpochDay()
            val (zoneOf, share) = form[d] ?: (null to null)
            val inputs = Readiness.Inputs(
                hrvMs = hrv(d),
                hrvUsual = nights.usual(NightMetric.HRV, day),
                sleepScore = scores[d]?.value,
                restingHr = nights.reading(NightMetric.RESTING_HR, day)?.value?.roundToInt(),
                restingUsual = nights.usual(NightMetric.RESTING_HR, day),
                formShare = share,
                recoveryHours = if (d == today && share == null) recoveryLeft(store, d, now) else null,
            )
            ReadinessDay(
                date = d,
                score = Readiness.score(inputs.without(leftOut), weights),
                hrvMs = inputs.hrvMs,
                hrvUsual = inputs.hrvUsual,
                hrvNights = nights.counted(NightMetric.HRV, day).size,
                sleepScore = inputs.sleepScore,
                restingHr = inputs.restingHr,
                restingUsual = inputs.restingUsual,
                formZone = zoneOf,
                recoveryHours = inputs.recoveryHours,
            )
        }
    }

    /**
     * Form zone and form ÷ fitness at the end of the day before each of [days] (a morning score
     * shouldn't count the day's own training), once fitness has [FitnessFatigue.SETTLED_DAYS] of
     * history from the first day with a load.
     */
    private fun formZones(loads: Map<LocalDate, Int>, days: List<LocalDate>): Map<LocalDate, Pair<FitnessFatigue.Zone, Double>> {
        val start = loads.filterValues { it > 0 }.keys.minOrNull() ?: return emptyMap()
        val lastEvening = days.last().minusDays(1)
        if (lastEvening < start) return emptyMap()
        val count = ChronoUnit.DAYS.between(start, lastEvening).toInt() + 1
        val series = FitnessFatigue.series(List(count) { loads[start.plusDays(it.toLong())] })
        return days.mapNotNull { d ->
            val i = ChronoUnit.DAYS.between(start, d.minusDays(1)).toInt()
            if (i + 1 < FitnessFatigue.SETTLED_DAYS || i !in series.indices) return@mapNotNull null
            val day = series[i]
            FitnessFatigue.zone(day.fitness, day.form)?.let { z -> d to (z to day.form / day.fitness) }
        }.toMap()
    }

    /** The band's latest recovery time, counted down from when it arrived. */
    private fun recoveryLeft(store: HealthStore, date: LocalDate, now: Instant): Double? {
        for (back in 0L..2L) {
            val summary = store.summary(date.minusDays(back)) ?: continue
            val hours = summary.recoveryHours ?: continue
            val at = summary.updatedAt ?: continue
            return Readiness.recoveryLeft(hours, at, now.epochSecond)
        }
        return null
    }
}
