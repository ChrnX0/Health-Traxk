package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * One day with the numbers its pages show: the band's summary settled with its minutes, what it has counted since, and the night
 * as the user corrected it. The tables hold each of those as it was recorded, so none of them alone has the day.
 */
internal data class DayShown(
    val date: LocalDate,
    val steps: Int?,
    val activeKcal: Int?,
    val distanceM: Int?,
    val standingHours: Int?,
    val restingHr: Int?,
    val avgHr: Int?,
    val avgStress: Int?,
    val avgSpo2: Int?,
    /** The night that ended that morning, its stretches as one; null without one, and on a day with only naps. */
    val night: HealthStore.Sleep?,
    val asleepMin: Int?,
    val napMin: Int?,
    val sleepScore: Int?,
    val hrvMs: Double?,
) {
    companion object {
        /** What each day goes out with, in order: a column's name and its value. */
        val COLUMNS: List<Pair<String, (DayShown) -> Any?>> = listOf(
            "date" to { it.date.toString() },
            "steps" to DayShown::steps,
            "active_kcal" to DayShown::activeKcal,
            "distance_m" to DayShown::distanceM,
            "standing_hours" to DayShown::standingHours,
            "resting_hr" to DayShown::restingHr,
            "avg_hr" to DayShown::avgHr,
            "avg_stress" to DayShown::avgStress,
            "avg_spo2" to DayShown::avgSpo2,
            "sleep_start" to { day -> day.night?.let { local(it.start, it.tz) } },
            "sleep_end" to { day -> day.night?.let { local(it.end, it.tz) } },
            "asleep_min" to DayShown::asleepMin,
            "deep_min" to { it.night?.deepMin },
            "light_min" to { it.night?.lightMin },
            "rem_min" to { it.night?.remMin },
            "awake_min" to { it.night?.awakeMin },
            "nap_min" to DayShown::napMin,
            "sleep_score" to DayShown::sleepScore,
            "hrv_ms" to DayShown::hrvMs,
        )

        private fun local(at: Long, tz: Int) = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochSecond(at).atOffset(ZoneOffset.ofTotalSeconds(tz)))
    }
}

/** Every day up to [today] with anything recorded, oldest first, or those since [from]. [counted] is what the band has said since the last sync. */
internal fun HealthStore.daysShown(
    zone: ZoneId, counted: Map<LocalDate, Counted> = emptyMap(), today: LocalDate = LocalDate.now(zone), from: LocalDate? = null,
): Sequence<DayShown> {
    val earliest = earliest()?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() } ?: return emptySequence()
    val first = if (from != null && from > earliest) from else earliest
    val sleeps = sleeps(0, Long.MAX_VALUE)
    val grouped = sleeps.byDay(zone)
    val nights = grouped.associateBy { it.date }
    val hrv = hrv(0, Long.MAX_VALUE).byMorning(grouped)
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }.mapNotNull { date ->
        val (start, end) = LocalDayWindow.bounds(date, zone)
        val minutes = aggregate(start, end)
        val summary = summary(date)
        val live = counted[date]?.stats.takeIf { date == today }
        val activity = DailyTotals.resolve(minutes.steps, minutes.activeKcal, minutes.activeKcalFloor, summary?.toSummaryCounters()).withLive(live)
        val slept = nights[date]
        val night = slept?.takeIf { !it.main.nap }?.whole { stages(it) }
        DayShown(
            date = date,
            steps = activity.steps,
            activeKcal = activity.activeKcal,
            distanceM = minutes.distance,
            standingHours = listOfNotNull(summary?.standingHours, live?.standingHours).maxOrNull(),
            restingHr = summary?.restingHr,
            avgHr = summary?.avgHr ?: minutes.avgHr,
            avgStress = summary?.avgStress ?: minutes.avgStress,
            avgSpo2 = summary?.avgSpo2 ?: minutes.avgSpo2,
            night = night?.session,
            asleepMin = slept?.sleptMinutes,
            napMin = slept?.napMinutes?.takeIf { it > 0 },
            sleepScore = night?.let { SleepScores.of(it.session, it.stages, sleeps)?.value },
            hrvMs = hrv[date],
        ).takeIf { day -> DayShown.COLUMNS.drop(1).any { (_, value) -> value(day) != null } }
    }
}
