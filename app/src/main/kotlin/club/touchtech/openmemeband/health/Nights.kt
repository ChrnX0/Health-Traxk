package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.boundedSleepStages
import club.touchtech.openmemeband.ui.health.SleepNight
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/** From the first minute to the last, awake or not. All that is known of a sleep without stages. */
internal val HealthStore.Sleep.inBedMinutes: Int get() = ((end - start) / 60).toInt().coerceAtLeast(0)

/** The sleeps by the day they ended on. The one place this is decided, so every screen has the same night. */
internal fun List<HealthStore.Sleep>.byDay(zone: ZoneId): List<SleepDays.Day<HealthStore.Sleep>> =
    SleepDays.group(map { SleepDays.Entry(it, it.start, it.end, it.recordedSleepMinutes ?: it.inBedMinutes, it.nap) }, zone)

/** The stretches the night was slept in, in order; none on a day with only naps. */
internal val SleepDays.Day<HealthStore.Sleep>.stretches: List<HealthStore.Sleep>
    get() = if (main.nap) emptyList() else SleepDays.stretches(main, extras.filter { !it.nap }, { it.start }, { it.end })

/** What was slept that day apart from the night: the naps, and a sleep hours away from it. */
internal val SleepDays.Day<HealthStore.Sleep>.naps: List<HealthStore.Sleep>
    get() = stretches.let { night -> (extras + main).filter { it !in night } }.sortedBy { it.start }

/** The night began with [first] and was over after [last], whichever stretch was the longest. On a day with only naps, the longest of them. */
internal val SleepDays.Day<HealthStore.Sleep>.first: HealthStore.Sleep get() = stretches.firstOrNull() ?: main
internal val SleepDays.Day<HealthStore.Sleep>.last: HealthStore.Sleep get() = stretches.maxByOrNull { it.end } ?: main

/**
 * The minutes slept that night, in all its stretches; naps are apart. Null when the band sent no stages for the
 * main one: time in bed isn't sleep, and passing it off as sleep would lift averages and meet goals.
 */
internal val SleepDays.Day<HealthStore.Sleep>.sleptMinutes: Int?
    get() = if (main.nap || main.recordedSleepMinutes == null) null else stretches.sumOf { it.recordedSleepMinutes ?: 0 }

/** The minutes in bed of a night whose sleep isn't known; null when it is, and on a day with only naps. */
internal val SleepDays.Day<HealthStore.Sleep>.inBedOnly: Int?
    get() = if (main.nap || main.recordedSleepMinutes != null) null else asOne.inBedMinutes

/** Asleep apart from the night. The band often sends a nap without stages, and then its whole length counts. */
internal val SleepDays.Day<HealthStore.Sleep>.napMinutes: Int
    get() = naps.sumOf { it.recordedSleepMinutes ?: it.inBedMinutes }

/**
 * The night as one sleep, from lying down to getting up, so one slept in two stretches has the same hours, stages and
 * score on every screen. The time up in between is time awake. What can't be added up (the averages, a score the band
 * or an import gave, the user's mark) is the longest stretch's.
 */
internal val SleepDays.Day<HealthStore.Sleep>.asOne: HealthStore.Sleep
    get() {
        val parts = stretches
        if (parts.size < 2) return main
        fun sum(of: (HealthStore.Sleep) -> Int?): Int? = of(main)?.let { own -> own + parts.filter { it !== main }.sumOf { of(it) ?: 0 } }
        return main.copy(
            start = parts.first().start, end = parts.maxOf { it.end },
            deepMin = sum { it.deepMin }, lightMin = sum { it.lightMin }, remMin = sum { it.remMin },
            awakeMin = sum { it.awakeMin }?.plus(parts.breaks().sumOf { (from, to) -> to - from }.div(60).toInt()),
        )
    }

/** [asOne] with its stages, which [stages] reads for each stretch. None when the longest has none: its length isn't known either. */
internal fun SleepDays.Day<HealthStore.Sleep>.whole(stages: (HealthStore.Sleep) -> List<HealthStore.Stage>): SleepNight {
    val own = stages(main)
    val parts = stretches
    if (parts.size < 2 || own.isEmpty()) return SleepNight(asOne, own)
    val slept = parts.flatMap { if (it === main) own else stages(it) }
    return SleepNight(asOne, (slept + parts.breaks().map { (from, to) -> HealthStore.Stage(from, to, SleepStage.AWAKE) }).sortedBy { it.start })
}

/** The times between one stretch and the next. */
private fun List<HealthStore.Sleep>.breaks(): List<Pair<Long, Long>> =
    zipWithNext { a, b -> a.end to b.start }.filter { (from, to) -> to > from }

/** The band has to have recorded this much after the last stretch for the night to be over. */
private const val OVER_AFTER_S = 3_600L

/**
 * Whether the night that ended on [date] is over, going by what the band sent and not by the clock: it sends a night
 * while it is still being slept, and part of a night always looks short. False without a night on that day.
 */
internal fun HealthStore.nightIsOver(date: LocalDate, zone: ZoneId): Boolean {
    val day = date.atStartOfDay(zone).toEpochSecond()
    val night = sleeps(day - 86_400, day + 86_400).byDay(zone).firstOrNull { it.date == date && !it.main.nap } ?: return false
    return minutes(night.last.end + OVER_AFTER_S, night.last.end + 86_400).isNotEmpty()
}

/** The moment closest to [from] that the clock reads [time] in [zone]: setting 23:40 back from 00:10 is the evening before. */
internal fun nearest(from: Long, time: LocalTime, zone: ZoneId): Long {
    val day = Instant.ofEpochSecond(from).atZone(zone).toLocalDate()
    return (-1L..1L).map { day.plusDays(it).atTime(time).atZone(zone).toEpochSecond() }.minBy { abs(it - from) }
}

/** One HRV a morning: the longest sleep's. A second sleep the same morning is another, shorter measure. */
internal fun List<HealthStore.Hrv>.byMorning(zone: ZoneId): Map<LocalDate, Double> =
    groupBy { Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() }.mapValues { (_, all) -> all.maxBy { it.end - it.start }.rmssd }

/** The night with the times the user corrected: stages outside them are left out, and so are their minutes. */
internal fun SleepNight.adjusted(to: SleepAdjustmentsStore.Adjustment?): SleepNight {
    if (to == null) return this
    val inside = boundedSleepStages(to.start, to.end, stages.map { SleepSegment(it.start, it.end, it.stage) })
        .map { HealthStore.Stage(it.start, it.end, it.stage) }
    fun minutes(stage: SleepStage, recorded: Int?): Int? {
        if (recorded == null || stages.isEmpty()) return recorded
        fun List<HealthStore.Stage>.of() = filter { it.stage == stage }.sumOf { it.end - it.start }
        return recorded - ((stages.of() - inside.of()) / 60).toInt()
    }
    val s = session
    return copy(
        session = s.copy(
            start = to.start, end = to.end,
            deepMin = minutes(SleepStage.DEEP, s.deepMin), lightMin = minutes(SleepStage.LIGHT, s.lightMin),
            remMin = minutes(SleepStage.REM, s.remMin), awakeMin = minutes(SleepStage.AWAKE, s.awakeMin),
        ),
        stages = inside,
    )
}
