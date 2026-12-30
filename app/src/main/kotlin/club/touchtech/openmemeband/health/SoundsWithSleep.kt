package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.PauseNight
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepReadingSeries
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.boundedSleepStages
import club.touchtech.openmemeband.protocol.cpap.of
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.sound.SnoredIn
import club.touchtech.openmemeband.protocol.sound.SoundNight
import club.touchtech.openmemeband.protocol.sound.SoundSlot
import club.touchtech.openmemeband.protocol.sound.Wakings
import club.touchtech.openmemeband.protocol.sound.WhileSnoring
import club.touchtech.openmemeband.protocol.sound.slots
import club.touchtech.openmemeband.protocol.sound.wakings
import club.touchtech.openmemeband.protocol.sound.whileSnoring
import club.touchtech.openmemeband.ui.health.SleepNight
import java.time.Instant
import java.time.ZoneId

/**
 * What the phone heard on a [night], beside what else was recorded in the same hours: the [sleep] of the band, the night of [day] or a nap, with its [oxygen], and
 * the [cpap]. Each is null when there is none. The phone, the band and the CPAP each go by their own clock.
 */
class SoundsWithSleep(
    val night: ListenedNight,
    val sounds: SoundNight,
    val day: SleepDays.Day<HealthStore.Sleep>? = null,
    val sleep: SleepNight? = null,
    val cpap: CpapWithSleep? = null,
    val oxygen: SleepReadingSeries? = null,
) {
    private val slept = sleep?.session?.let { Span(it.start, it.end) }

    /** The stages of the sleep, in order. Empty when nobody knows them. */
    val stages: List<SleepSegment> =
        slept?.let { boundedSleepStages(it.start, it.end, sleep!!.stages.map { stage -> SleepSegment(stage.start, stage.end, stage.stage) }) }.orEmpty()

    /** From the first thing that the phone or the band says to the last. */
    val hours: Span = if (slept == null) night.hours else Span(minOf(night.start, slept.start), maxOf(night.end, slept.end))

    /** The night cut in slots of one length, those of a chart. */
    val slots: List<SoundSlot> = sounds.slots(hours, if (hours.seconds < SHORT_S) 60 else 300)

    /** For how long the phone heard in each stage of the sleep, and how much of it was snoring. */
    val byStage: Map<SleepStage, SnoredIn> = stages.groupBy({ it.stage }) { Span(it.start, it.end) }.snored()

    /** The same with the mask of the CPAP on (true) and off (false) while the person slept. Empty when the CPAP gave no hours of the mask. */
    val byMask: Map<Boolean, SnoredIn> = cpap?.mask.orEmpty().let { mask ->
        val within = slept ?: night.hours
        // Nobody knows for how long a mask that never came off was on, so what comes after it is neither with it nor without.
        val told = mask.mapIndexed { i, on -> Span(on.start, on.end ?: mask.getOrNull(i + 1)?.start ?: within.end) }.filter { it.end > within.start && it.start < within.end }
        val off = (listOf(within.start) + told.map { it.end }).zip(told.map { it.start } + within.end, ::Span).filter { it.seconds > 0 }
        val on = mask.mapNotNull { span -> span.end?.let { Span(maxOf(span.start, within.start), minOf(it, within.end)) } }.filter { it.seconds > 0 }
        if (told.isEmpty()) emptyMap() else mapOf(true to on, false to off).snored()
    }

    /** The same in the parts of the night with the sign of pauses in the breathing (true) and in those that are clear and have none (false). */
    fun byPauses(pauses: PauseNight): Map<Boolean, SnoredIn> = pauses.stretches.groupBy({ it.sign }) { Span(it.start, it.end) }.snored()

    /** The oxygen in the blood while the person snored, and in the rest of what was heard. */
    val oxygenSnoring: WhileSnoring? = oxygen?.let { sounds.whileSnoring(it.samples) }

    /** What woke the person up, perhaps. Null without the stages of the sleep. */
    val wakings: Wakings? = stages.takeIf { it.isNotEmpty() }?.let(sounds::wakings)

    /** Whether the CPAP was on in some of what was heard: what it blows, and the air that gets out of the mask, may sound like a snore. */
    val besideCpap: Boolean get() = cpap != null

    /** A part that was hardly heard says nothing. */
    private fun <T> Map<T, List<Span>>.snored(): Map<T, SnoredIn> = mapValues { (_, spans) -> sounds.during(spans) }.filterValues { it.heard >= ENOUGH_MS }

    private companion object {
        const val SHORT_S = 2 * 3_600L
        const val ENOUGH_MS = 5 * 60_000L
    }
}

private fun HealthStore.heardOn(night: ListenedNight) = SoundNight(night.parts.flatMap { minutesHeard(it.start) })

/** Of these, what has the most of [hours] in it. Null when none has any. */
private fun <T> Collection<T>.sharingMost(hours: Span, of: (T) -> Span): T? = maxByOrNull { SessionOverlap.shared(of(it), hours) }?.takeIf { SessionOverlap.shared(of(it), hours) > 0 }

/** The listened night with the most of [sleep], the night of [day] whole. Null when the phone listened to none of it. */
internal fun HealthStore.soundsOf(day: SleepDays.Day<HealthStore.Sleep>, sleep: SleepNight, cpap: CpapWithSleep?, oxygen: SleepReadingSeries?): SoundsWithSleep? {
    val hours = Span(sleep.session.start, sleep.session.end)
    return listeningsIn(hours.start - DAY_S, hours.end + DAY_S).nights().sharingMost(hours) { it.hours }?.let { SoundsWithSleep(it, heardOn(it), day.takeUnless { sleep.session.nap }, sleep, cpap, oxygen) }
}

/** The listened night that began at [start], with the sleep that it heard most of, a night or a nap. Null when it isn't here. */
internal fun HealthStore.soundNight(start: Long, zone: ZoneId): SoundsWithSleep? {
    val night = listeningsIn(start - DAY_S, start + 2 * DAY_S).nights().firstOrNull { it.start == start } ?: return null
    val days = sleeps(night.start - 2 * DAY_S, night.end + 2 * DAY_S).byDay(zone)
    val whole = whole(days)
    val nights = days.filter { !it.main.nap }.associateBy { whole.getValue(it.date).session }
    val slept = (nights.keys + days.flatMap { it.naps }).sharingMost(night.hours) { Span(it.start, it.end) }
    val day = nights[slept]
    val sleep = slept?.let { if (day != null) whole.getValue(day.date) else SleepNight(it, stages(it)) }
    val cpap = if (day != null) cpapOf(day.date, sleep!!) else cpapDuring(night.hours, zone)
    return SoundsWithSleep(night, heardOn(night), day, sleep, cpap, slept?.let { nightReadings(it).shown.oxygen })
}

/** The night of the CPAP that was on in some of [hours], which aren't those of a night of the band. */
private fun HealthStore.cpapDuring(hours: Span, zone: ZoneId): CpapWithSleep? {
    fun day(time: Long) = Instant.ofEpochSecond(time).atZone(zone).toLocalDate()
    val night = cpapNights(day(hours.start).minusDays(1), day(hours.end)).of(day(hours.end), hours.start, hours.end)
    return night?.let { CpapWithSleep(it) }?.takeIf { both -> both.hours?.let { SessionOverlap.shared(it, hours) > 0 } == true }
}

private const val DAY_S = 86_400L
