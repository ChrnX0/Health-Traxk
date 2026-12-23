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
    get() = if (main.nap) emptyList() else (extras + main).filter { !it.nap }.sortedBy { it.start }

/**
 * The minutes slept that night, in all its stretches; naps are apart. Null when the band sent no stages for the
 * main one: time in bed isn't sleep, and passing it off as sleep would lift averages and meet goals.
 */
internal val SleepDays.Day<HealthStore.Sleep>.sleptMinutes: Int?
    get() = if (main.nap || main.recordedSleepMinutes == null) null else stretches.sumOf { it.recordedSleepMinutes ?: 0 }

/** The minutes in bed of a night whose sleep isn't known; null when it is, and on a day with only naps. */
internal val SleepDays.Day<HealthStore.Sleep>.inBedOnly: Int?
    get() = if (main.nap || main.recordedSleepMinutes != null) null else main.inBedMinutes

/** Asleep in naps. The band often sends one without stages, and then its whole length counts. */
internal val SleepDays.Day<HealthStore.Sleep>.napMinutes: Int
    get() = (extras + main).filter { it.nap }.sumOf { it.recordedSleepMinutes ?: it.inBedMinutes }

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
