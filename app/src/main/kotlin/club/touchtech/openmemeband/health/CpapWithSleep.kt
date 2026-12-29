package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.boundedSleepStages
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapDetail
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MaskSpan
import club.touchtech.openmemeband.protocol.cpap.awayFrom
import club.touchtech.openmemeband.protocol.cpap.byStage
import club.touchtech.openmemeband.protocol.cpap.of
import club.touchtech.openmemeband.protocol.cpap.worn
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.health.SleepNight
import java.time.LocalDate
import java.time.ZoneId

/**
 * A [night] of the CPAP beside the [sleep] the band recorded, from which the person woke on [day]; both are null when the band has none of it.
 * Each keeps the hours of its own clock: where the two don't match, that is what there is to see. [detail] is what only the CPAP itself tells, and null
 * for a night that myAir told.
 */
class CpapWithSleep(val night: CpapNight, val day: LocalDate? = null, val sleep: SleepNight? = null, val detail: CpapDetail? = null) {
    /** What shows that nights that came the way this one did are read right. Among [club.touchtech.openmemeband.features.SettingRecords.proven] once one has. */
    val proof: String get() = if (detail != null) AirSenseReader.PROOF else MyAirSyncer.PROOF

    /** The sleep, when it was in the hours of the CPAP. A nap of the day after, with the band off at night, says nothing of them. */
    private val together = sleep?.session?.takeIf { slept -> night.began?.let { it < slept.end } == true && night.ended?.let { it > slept.start } == true }

    /** The CPAP's day goes from noon to noon. What it noted far from this sleep, such as a nap of the afternoon, is no part of the night. */
    private val apart: List<MaskSpan> = together?.let { night.mask.awayFrom(it.start, it.end) }.orEmpty()

    /** When the mask was on in this night. */
    val mask: List<MaskSpan> = night.mask - apart.toSet()

    /** For how many minutes it was on at other hours of the CPAP's day. */
    val elsewhere: Int = (apart.sumOf { it.end!! - it.start } / 60).toInt()

    /** For how many minutes it was on in this night: all that the CPAP counted but for [elsewhere]. */
    val use: Int? = night.usageMinutes?.let { (it - elsewhere).coerceAtLeast(0) }

    /** What the CPAP noted in this night that has an hour, in order. */
    val events: List<BreathingEvent> =
        night.events.filter { event -> event.time?.let { at -> apart.none { at >= it.start && at <= it.end!! } } == true }.sortedBy { it.time }

    private val began = if (apart.isEmpty()) night.began else (mask.map { it.start } + events.map { it.time!! }).min()
    private val ended = if (apart.isEmpty()) night.ended else (mask.map { it.end ?: it.start } + events.map { it.end ?: it.time!! }).max()

    /** The stages of that sleep, in order. Empty when nobody knows them for these hours. */
    val stages: List<SleepSegment> =
        together?.let { slept -> boundedSleepStages(slept.start, slept.end, sleep!!.stages.map { SleepSegment(it.start, it.end, it.stage) }) }.orEmpty()

    /** From the first thing that either says to the last. Null when the CPAP gave no hours. */
    val hours: Span? = if (began == null || ended == null) null else {
        val from = minOf(began, together?.start ?: began)
        Span(from, maxOf(ended, together?.end ?: ended, from + SHORTEST_S))
    }

    /** How many of the events the CPAP counts began in each stage, and under null how many in none. */
    val counted: Map<SleepStage?, Int> = night.counted.byStage(stages)

    /** For how long the mask was on in each stage, in seconds. */
    val worn: Map<SleepStage, Long> = mask.worn(stages)

    private companion object {
        /** What nobody would see the width of. */
        const val SHORTEST_S = 60L
    }
}

/** The night of the CPAP that goes with [sleep], the whole one from which the person woke on [day]. */
internal fun HealthStore.cpapOf(day: LocalDate, sleep: SleepNight): CpapWithSleep? =
    cpapNights(day.minusDays(1), day).of(day, sleep.session.start, sleep.session.end)?.let { CpapWithSleep(it, day, sleep, cpapDetail(it.evening)) }

/** The night of the CPAP that began on [evening], with the sleep that [cpapOf] would find it by. Null when it isn't here. */
internal fun HealthStore.cpapNight(evening: LocalDate, zone: ZoneId): CpapWithSleep? {
    val night = cpapNights(evening, evening).firstOrNull() ?: return null
    fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()
    val days = sleeps(start(evening.minusDays(1)), start(evening.plusDays(3))).byDay(zone).associateBy { it.date }
    // Nearly every night ends on the day after; one that was over before midnight is of its own evening.
    return listOf(evening.plusDays(1), evening).firstNotNullOfOrNull { date ->
        days[date]?.let { cpapOf(date, whole(listOf(it)).getValue(date)) }?.takeIf { it.night.evening == evening }
    } ?: CpapWithSleep(night, detail = cpapDetail(evening))
}
