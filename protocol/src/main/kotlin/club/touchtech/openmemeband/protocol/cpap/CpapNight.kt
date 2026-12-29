package club.touchtech.openmemeband.protocol.cpap

import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import java.time.LocalDate

/**
 * One thing a CPAP noted about the breathing. [name] is the word myAir uses for it, kept as it came. The times are Unix seconds by the
 * CPAP's own clock, never corrected. What it didn't say is null.
 */
public data class BreathingEvent(val name: String, val start: Long?, val end: Long?, val seconds: Int?) {
    public enum class Kind(internal val word: String?) {
        /** The way for the air closed, or nearly. */
        OBSTRUCTIVE("obstructiveApnea"),

        /** The way for the air stayed open, and the breathing stopped. */
        CENTRAL("centralApnea"),

        /** An apnea the CPAP gave no kind to. */
        APNEA("apnea"),
        HYPOPNEA("hypopnea"),

        /** Breaths with more and more effort, up to a brief waking. */
        RERA("rera"),

        /** A word this version doesn't know. */
        OTHER(null),
        ;

        /** Whether it is one of those the CPAP counts for its events an hour. */
        public val counts: Boolean get() = this != RERA && this != OTHER

        /** Whether it says what sort of apnea it was. */
        internal val told: Boolean get() = this == OBSTRUCTIVE || this == CENTRAL
    }

    public val kind: Kind get() = Kind.entries.firstOrNull { it.word == name } ?: Kind.OTHER

    /** When it happened: its start or, when only the end came, that. */
    public val time: Long? get() = start ?: end

    /** For how long, in seconds. Null when nobody knows, as for one marked at a moment alone. */
    public val length: Int? get() = (seconds ?: if (start != null && end != null) (end - start).toInt() else null)?.takeIf { it > 0 }

    internal fun touches(other: BreathingEvent): Boolean {
        val from = time ?: return false
        val since = other.time ?: return false
        return from <= (other.end ?: since) && (end ?: from) >= since
    }
}

/** Something that happened to the machine, in myAir's own word: `maskOn`, `maskOff`, `therapyStart`, `therapyStop`, `powerOff`. */
public data class MachineEvent(val name: String, val time: Long)

/** A stretch with the mask on, Unix seconds by the CPAP's clock. [end] is null when it never said that the mask came off. */
public data class MaskSpan(val start: Long, val end: Long?)

/** What a CPAP noted in a stretch of time: the [events] that touch it and the [mask] as it was on, each whole. */
public data class CpapStretch(val events: List<BreathingEvent>, val mask: List<MaskSpan>)

/** The CPAP itself: its [name] and when it last [sent] a night to its maker, Unix seconds. */
public data class CpapMachine(val name: String?, val sent: Long?)

/**
 * A night on the CPAP, as myAir or the CPAP itself tells it. A null says that nobody told; nothing here is worked out in its place.
 */
public data class CpapNight(
    /** The evening it began. myAir's day goes from noon to noon, so what begins after midnight is still of the evening before. */
    val evening: LocalDate,
    val usageMinutes: Int? = null,
    /** Apneas and hypopneas an hour, as the CPAP counted them. */
    val ahi: Double? = null,
    val apneas: Double? = null,
    val hypopneas: Double? = null,
    /** Air lost around the mask, litres a minute. */
    val leak: Double? = null,
    /** How many times the mask went on. */
    val maskTimes: Int? = null,
    val apneaSeconds: Int? = null,
    /** myAir's own score, of 100, and the four it adds up: use of 70, leak of 20, events of 5, mask of 5. */
    val score: Int? = null,
    val usageScore: Int? = null,
    val leakScore: Int? = null,
    val ahiScore: Int? = null,
    val maskScore: Int? = null,
    /** Every event as it came. Null when myAir gave no list, empty when the night had none. */
    val breathing: List<BreathingEvent>? = null,
    val machine: List<MachineEvent>? = null,
) {
    /** Whether the CPAP was used at all. */
    val used: Boolean get() = (usageMinutes ?: 0) > 0 || !breathing.isNullOrEmpty() || !machine.isNullOrEmpty()

    /** The first thing it noted that has an hour. */
    val began: Long? get() = (machine.orEmpty().map { it.time } + breathing.orEmpty().mapNotNull { it.time }).minOrNull()

    /** The end of the last thing it noted that has an hour. */
    val ended: Long? get() = (machine.orEmpty().map { it.time } + breathing.orEmpty().mapNotNull { it.end ?: it.start }).maxOrNull()

    /** Whether myAir told the events one by one: an empty list beside events an hour didn't. Without it, a night with no event in the list isn't a night without events. */
    val timed: Boolean get() = breathing != null && (breathing.isNotEmpty() || (ahi ?: 0.0) <= 0)

    /** The [breathing], each thing once: nobody stops breathing twice at the same time, so an apnea with no kind on top of one that has it is the same. */
    val events: List<BreathingEvent> get() = breathing.orEmpty().let { all ->
        val told = all.filter { it.kind.told }
        all.filterNot { event -> event.kind == BreathingEvent.Kind.APNEA && told.any { it.touches(event) } }
    }

    /** The [events] the CPAP counts for its number an hour. */
    val counted: List<BreathingEvent> get() = events.filter { it.kind.counts }

    /** When the mask was on. A CPAP that says nothing of the mask is taken by when the therapy ran. */
    val mask: List<MaskSpan> get() {
        val moments = machine.orEmpty().sortedBy { it.time }
        val on = if (moments.any { it.name == "maskOn" }) "maskOn" else "therapyStart"
        val spans = ArrayList<MaskSpan>()
        for (moment in moments) {
            val open = spans.lastOrNull()?.takeIf { it.end == null }
            if (moment.name == on && open == null) spans += MaskSpan(moment.time, null)
            if (moment.name in OFF && open != null) spans[spans.lastIndex] = open.copy(end = moment.time)
        }
        return spans
    }

    /** This night with what it lacks taken from [other], another answer about the same one. */
    public fun orElse(other: CpapNight): CpapNight = CpapNight(
        evening, usageMinutes ?: other.usageMinutes, ahi ?: other.ahi, apneas ?: other.apneas, hypopneas ?: other.hypopneas, leak ?: other.leak,
        maskTimes ?: other.maskTimes, apneaSeconds ?: other.apneaSeconds, score ?: other.score, usageScore ?: other.usageScore,
        leakScore ?: other.leakScore, ahiScore ?: other.ahiScore, maskScore ?: other.maskScore, breathing ?: other.breathing, machine ?: other.machine,
    )

    /** How much of it shows between [start] and [end], in seconds; an event alone counts as one. */
    internal fun within(start: Long, end: Long): Long {
        val last = ended ?: return 0
        return mask.sumOf { (minOf(it.end ?: last, end) - maxOf(it.start, start)).coerceAtLeast(0) } +
            breathing.orEmpty().count { event -> event.time?.let { it in start..end } == true }
    }

    private companion object {
        val OFF = setOf("maskOff", "therapyStop", "powerOff")
    }
}

/**
 * The nights with use, oldest first, each with what both answers about it say: these, the summaries, and the [timelines]. Where both have
 * a number, the summary's stays: its minutes aren't rounded.
 */
public fun List<CpapNight>.joined(timelines: List<CpapNight>): List<CpapNight> {
    val rest = timelines.associateBy { it.evening }.toMutableMap()
    return (map { summary -> rest.remove(summary.evening)?.let(summary::orElse) ?: summary } + rest.values).filter { it.used }.sortedBy { it.evening }
}

/**
 * The night of the CPAP that goes with the band's sleep from [start] to [end], Unix seconds, from which the person woke on [day]: the one
 * of the evening before, or the one of that same day when it has more of those hours, as for a sleep that began after noon.
 */
public fun List<CpapNight>.of(day: LocalDate, start: Long, end: Long): CpapNight? {
    val before = firstOrNull { it.evening == day.minusDays(1) }
    val same = firstOrNull { it.evening == day } ?: return before
    return if (same.within(start, end) > (before?.within(start, end) ?: 0)) same else before
}

/**
 * Whether the mask was on for nearly all of a sleep from [start] to [end], Unix seconds, that something else timed, and for little else: the
 * two hardly ever do that when the hours of one of them were read wrong. A night too short to tell doesn't.
 */
public fun CpapNight.fits(start: Long, end: Long): Boolean {
    val worn = mask.mapNotNull { span -> span.end?.let { span.start to it } }
    val both = worn.sumOf { (on, off) -> (minOf(off, end) - maxOf(on, start)).coerceAtLeast(0) }
    val either = worn.sumOf { (on, off) -> off - on } + (end - start) - both
    return both >= LONG_ENOUGH_S && both >= either * NEARLY_ALL
}

private const val LONG_ENOUGH_S = 3 * 3_600L
private const val NEARLY_ALL = 0.7

/**
 * The stretches with the mask that are no part of a sleep from [start] to [end], Unix seconds: more than an hour away from it and from every stretch
 * that is part of it. Empty when none was near that sleep, and one that never said when it ended isn't judged.
 */
public fun List<MaskSpan>.awayFrom(start: Long, end: Long): List<MaskSpan> {
    var from = start
    var to = end
    val away = toMutableList()
    var near = 0
    while (true) {
        val next = away.firstOrNull { it.start <= to + APART_S && (it.end ?: it.start) >= from - APART_S } ?: break
        away -= next
        near++
        from = minOf(from, next.start)
        to = maxOf(to, next.end ?: next.start)
    }
    return if (near == 0) emptyList() else away.filter { it.end != null }
}

private const val APART_S = 3_600L

/** What these nights have between two moments, [from] and [to], Unix seconds by the CPAP's clock. An event nobody knows the hour of isn't in it. */
public fun List<CpapNight>.between(from: Long, to: Long): CpapStretch = CpapStretch(
    events = flatMap { it.events }.filter { event -> event.time?.let { it < to && (event.end ?: it) >= from } == true }.sortedBy { it.time },
    mask = flatMap { it.mask }.filter { it.start < to && (it.end ?: Long.MAX_VALUE) > from }.sortedBy { it.start },
)

/** The stage of a sleep at [time], Unix seconds. Null when it is in none. */
public fun List<SleepSegment>.at(time: Long): SleepStage? = firstOrNull { time >= it.start && time < it.end }?.stage

/** How many of these events began in each stage of a sleep. Under null, those that began in none. One without its hour isn't counted. */
public fun List<BreathingEvent>.byStage(stages: List<SleepSegment>): Map<SleepStage?, Int> =
    mapNotNull { it.time }.groupingBy(stages::at).eachCount()

/**
 * For how long, in seconds, the mask was on in each stage of a sleep. A stage without it isn't there, nor is a stretch that never said when it
 * ended: nobody knows how long that was.
 */
public fun List<MaskSpan>.worn(stages: List<SleepSegment>): Map<SleepStage, Long> {
    val worn = LinkedHashMap<SleepStage, Long>()
    for (stage in stages) for (span in this) {
        val both = minOf(span.end ?: continue, stage.end) - maxOf(span.start, stage.start)
        if (both > 0) worn.merge(stage.stage, both, Long::plus)
    }
    return worn
}

/** What a list of nights says of each one. The rest of a night is read when it is opened. */
public data class CpapSummary(val evening: LocalDate, val usageMinutes: Int?, val ahi: Double?)

/** The events an hour of all these nights as if they were one: each weighs by its hours of use. Null when no night has both numbers. */
public fun List<CpapSummary>.eventsAnHour(): Double? {
    val known = mapNotNull { night -> night.ahi?.let { ahi -> night.usageMinutes?.takeIf { it > 0 }?.let { ahi to it } } }
    return if (known.isEmpty()) null else known.sumOf { (ahi, minutes) -> ahi * minutes } / known.sumOf { (_, minutes) -> minutes }
}
