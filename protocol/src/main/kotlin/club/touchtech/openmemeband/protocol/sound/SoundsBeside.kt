package club.touchtech.openmemeband.protocol.sound

import club.touchtech.openmemeband.protocol.activity.SleepReading
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.Span

// What was heard in a night held against what the band measured in the same hours. All of it goes by the clock alone: it says that two things came
// together, and never that one of them made the other.

/**
 * A slot of the chart of a night, from [start] (Unix seconds). The microphone heard for [heard] ms of it, [snored] of them of snoring, whose loudest
 * snore was [over] dB above the quiet. The [others] are the sounds with their middle in it that are no snores, in order.
 */
public data class SoundSlot(val start: Long, val heard: Long, val snored: Long, val over: Int?, val others: List<NightSound>)

/** What a sensor read on average [snoring] and in the [rest] of the time that the phone heard. */
public data class WhileSnoring(val snoring: Double, val rest: Double)

/** The person woke up at [at] (Unix seconds), and [sound] came right before that. */
public data class WokenAfter(val at: Long, val sound: NightSound)

/**
 * How many [times] the person woke up while the phone heard, and [after] a sound at which of them. Sounds come all night, so some come right before a
 * waking that they had no part in: at any moment of the sleep a waking would have had one before it with a probability of [chance].
 */
public data class Wakings(val times: Int, val after: List<WokenAfter>, val chance: Double)

/** The [hours] of the night in slots of so many [seconds], the last of which may be shorter. */
public fun SoundNight.slots(hours: Span, seconds: Long): List<SoundSlot> {
    // One or two snores by themselves are no snoring, here as in the time that the night has of it.
    val snored = snores.filter { snore -> snoring.any { snore.start >= it.start && snore.end <= it.end } }
    val others = others.sortedBy { it.start }
    return (hours.start until hours.end step seconds).map { start ->
        val slot = Span(start, minOf(start + seconds, hours.end))
        val own = slot.start * 1000 until slot.end * 1000
        val told = during(listOf(slot))
        SoundSlot(
            start, told.heard, told.snored,
            snored.filter { it.start <= own.last && it.end > own.first }.maxOfOrNull { it.over }, others.filter { (it.start + it.end) / 2 in own },
        )
    }
}

/**
 * The mean of [readings] while the person snored and in the rest of what was heard. The oxygen of the blood follows the breath by a while, and the wrist
 * tells it later still, so a reading up to [LATER_S] after a snore is one of the snoring too. Null with fewer than [FEWEST_READINGS] of either.
 */
public fun SoundNight.whileSnoring(readings: List<SleepReading>): WhileSnoring? {
    val (snoring, rest) = readings.filter { hears(it.time) }.partition { reading ->
        snoring.any { reading.time * 1000 in it.start..it.end + LATER_S * 1000 }
    }
    return if (minOf(snoring.size, rest.size) < FEWEST_READINGS) null else WhileSnoring(snoring.map { it.value }.average(), rest.map { it.value }.average())
}

/** The times that the person woke up in a sleep with these [stages], in order, and the loudest sound right before each. */
public fun SoundNight.wakings(stages: List<SleepSegment>): Wakings {
    val sounds = others.map { it to it.before() }
    val woken = stages.zipWithNext().filter { (before, now) -> before.stage !in UP && now.stage in UP && hears(now.start) }.map { (_, now) -> now.start }
    val after = woken.mapNotNull { at -> sounds.filter { (_, span) -> at in span.start until span.end }.maxByOrNull { (sound, _) -> sound.over }?.let { WokenAfter(at, it.first) } }

    val asleep = stages.filter { it.stage !in UP }.map { Span(it.start, it.end) }
    val beside = sounds.map { it.second }.sortedBy { it.start }.fold(emptyList<Span>()) { spans, next ->
        val last = spans.lastOrNull()
        if (last != null && next.start <= last.end) spans.dropLast(1) + Span(last.start, maxOf(last.end, next.end)) else spans + next
    }
    val both = asleep.flatMap { sleep -> beside.map { Span(maxOf(sleep.start, it.start), minOf(sleep.end, it.end)) } }.filter { it.seconds > 0 }
    val heard = during(asleep).heard
    return Wakings(woken.size, after, if (heard > 0) during(both).heard.toDouble() / heard else 0.0)
}

/** All that isn't a snore. */
private val SoundNight.others get() = coughs + voices + noises

/**
 * The moments that this sound came right before. The band knows a waking to the minute, so one that began up to [EARLY_S] after it may still have come first.
 * Not a noise that nobody knows the source of: the person's own turning on waking up sounds like that.
 */
private fun NightSound.before(): Span = Span(start / 1000 - (if (kind == SoundKind.NOISE && source == null) 0 else EARLY_S), end / 1000 + BEFORE_S)

private const val LATER_S = 60L
private const val FEWEST_READINGS = 10
private const val BEFORE_S = 90L
private const val EARLY_S = 30L
private val UP = setOf(SleepStage.AWAKE, SleepStage.OUT_OF_BED)
