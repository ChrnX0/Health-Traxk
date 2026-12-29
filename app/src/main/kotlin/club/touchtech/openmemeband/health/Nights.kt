package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import club.touchtech.openmemeband.protocol.activity.TimeInBed
import club.touchtech.openmemeband.protocol.activity.boundedSleepStages
import club.touchtech.openmemeband.protocol.activity.clockMinutes
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.health.SleepNight
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/** From falling asleep to waking up, awake or not in between. All that is known of a sleep without stages. */
internal val HealthStore.Sleep.lengthMinutes: Int get() = ((end - start) / 60).toInt().coerceAtLeast(0)

/** From lying down to waking up; from falling asleep when nobody knows when they lay down. */
internal val HealthStore.Sleep.inBedMinutes: Int get() = clockMinutes(inBed ?: start, end)

/** How the time in bed went. Null for a nap, and when nobody knows when they lay down. */
internal val HealthStore.Sleep.timeInBed: TimeInBed?
    get() = inBed?.takeIf { !nap }?.let { TimeInBed(it, start, end, recordedSleepMinutes, awakeMin) }

/** The sleeps by the day they ended on. The one place this is decided, so every screen has the same night. */
internal fun List<HealthStore.Sleep>.byDay(zone: ZoneId): List<SleepDays.Day<HealthStore.Sleep>> =
    SleepDays.group(map { SleepDays.Entry(it, it.start, it.end, it.recordedSleepMinutes ?: it.lengthMinutes, it.nap) }, zone)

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
    get() = naps.sumOf { it.recordedSleepMinutes ?: it.lengthMinutes }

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
            start = parts.first().start, end = parts.maxOf { it.end }, inBed = parts.first().inBed,
            recorded = if (parts.all { it.recorded == null }) null else Span(parts.minOf { it.recordedStart }, parts.maxOf { it.recordedEnd }),
            deepMin = sum { it.deepMin }, lightMin = sum { it.lightMin }, remMin = sum { it.remMin },
            awakeMin = sum { it.awakeMin }?.plus(parts.breaks().sumOf { (from, to) -> to - from }.div(60).toInt()),
        )
    }

/** The minutes of each stage of the night as [asOne]; null on a day with only naps. */
internal val SleepDays.Day<HealthStore.Sleep>.stageMinutes: SleepStageMinutes?
    get() = if (main.nap) null else asOne.run { SleepStageMinutes(deepMin, lightMin, remMin, awakeMin) }

/** [asOne] with its stages, which [stages] reads for each stretch. None when the longest has none: its length isn't known either. */
internal fun SleepDays.Day<HealthStore.Sleep>.whole(stages: (HealthStore.Sleep) -> List<HealthStore.Stage>): SleepNight {
    val own = stages(main)
    val parts = stretches
    if (parts.size < 2 || own.isEmpty()) return SleepNight(asOne, own)
    val slept = parts.flatMap { if (it === main) own else stages(it) }
    return SleepNight(asOne, (slept + parts.breaks().map { (from, to) -> HealthStore.Stage(from, to, SleepStage.AWAKE) }).sortedBy { it.start })
}

/** Each of [days] as one night with its stages, by its date. All are read at once. */
internal fun HealthStore.whole(days: Collection<SleepDays.Day<HealthStore.Sleep>>): Map<LocalDate, SleepNight> {
    val stages = stages(days.flatMap { it.stretches + it.main })
    return days.associate { day -> day.date to day.whole(stages::getValue) }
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
    val over = night.last.end + OVER_AFTER_S
    // A sync that is cut short can bring the whole morning and leave the night as it was at three. And when a night came isn't enough: once
    // the band has closed it and the app has it, it isn't listed again, so one that came on waking up would stay unfinished all day.
    val file = sleepRawFile(night.last.start)
    val asOf = file?.let { nightsTakenAt(context, it.band) ?: receivedAt(it.id, it.band) }
    return (asOf == null || asOf >= over) && minutes(over, night.last.end + 86_400).isNotEmpty()
}

/** The moment closest to [from] that the clock reads [time] in [zone]: setting 23:40 back from 00:10 is the evening before. */
internal fun nearest(from: Long, time: LocalTime, zone: ZoneId): Long {
    val day = Instant.ofEpochSecond(from).atZone(zone).toLocalDate()
    return (-1L..1L).map { day.plusDays(it).atTime(time).atZone(zone).toEpochSecond() }.minBy { abs(it - from) }
}

/** The HRV of each of [nights], by the morning it ended on. One measured over a nap or a second sleep is no night's. */
internal fun List<HealthStore.Hrv>.byMorning(nights: List<SleepDays.Day<HealthStore.Sleep>>): Map<LocalDate, Double> = buildMap {
    for (night in nights) {
        if (night.main.nap) continue
        SleepDays.during(night.main.start, night.main.end, this@byMorning, { it.start }, { it.end })?.rmssd?.let { put(night.date, it) }
    }
}

/** The stages between [start] and [end], cut where they cross. */
internal fun List<HealthStore.Stage>.within(start: Long, end: Long): List<HealthStore.Stage> =
    boundedSleepStages(start, end, map { SleepSegment(it.start, it.end, it.stage) }).map { HealthStore.Stage(it.start, it.end, it.stage) }

/**
 * This sleep with the times the user gave it. What the band recorded outside them is left out of the minutes, going by
 * the recorded [stages], and nothing is made up for time that was added. The averages can't be split, so they stay.
 */
internal fun HealthStore.Sleep.corrected(to: Span, stages: List<HealthStore.Stage>): HealthStore.Sleep {
    val inside = stages.within(to.start, to.end)
    fun List<HealthStore.Stage>.minutes(stage: SleepStage) = (filter { it.stage == stage }.sumOf { it.end - it.start } / 60).toInt()
    fun left(stage: SleepStage, recorded: Int?) = recorded?.let { (it - (stages.minutes(stage) - inside.minutes(stage))).coerceAtLeast(0) }
    val minutes = listOf(left(SleepStage.DEEP, deepMin), left(SleepStage.LIGHT, lightMin), left(SleepStage.REM, remMin), left(SleepStage.AWAKE, awakeMin))
    // Without stages nobody knows which minutes were outside: each kind gives up its share, so what is left fits.
    val room = ((to.end - to.start) / 60).toInt()
    val total = minutes.sumOf { it ?: 0 }
    var before = 0
    fun share(kind: Int) = if (total <= room) kind else ((before + kind) * room / total - before * room / total).also { before += kind }
    val (deep, light, rem, awake) = minutes.map { kind -> kind?.let { share(it) } }
    return copy(
        start = to.start, end = to.end, recorded = Span(start, end),
        deepMin = deep, lightMin = light, remMin = rem, awakeMin = awake,
        // A score given with the record was for the recorded times; with the minutes known, the app works out one for these.
        score = score.takeIf { deep == null || light == null },
        inBed = inBed?.takeIf { it <= to.start },
    )
}
