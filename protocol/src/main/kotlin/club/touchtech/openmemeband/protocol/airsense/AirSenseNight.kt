package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent.Kind
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.Spread
import kotlin.math.abs

/*
 * A night of the CPAP out of the logs of the machine itself, each checked against what the machine added up of that same day.
 */

private const val MINUTE_MS = 60_000L
private const val DAY_MS = 86_400_000L

/** When the mask first went on, Unix milliseconds by the machine's clock. */
public val AirSenseDay.on: Long? get() = sessions.minOfOrNull { it.start }

/** When it last came off, to the minute. */
public val AirSenseDay.off: Long? get() = sessions.maxOfOrNull { it.start + it.minutes * MINUTE_MS }

/**
 * The night of this day, with those of the [events] and of the [moments] of the mask that are of it. Null when the CPAP wasn't used.
 *
 * The machine drops the oldest of its logs, each when it wants the room. So the events are only told when there are as many of them as it
 * counted, and the mask to the second when the times add up to its own.
 */
public fun AirSenseDay.night(events: List<StoredEvent>, moments: List<MachineEvent>): CpapNight? {
    if (minutes <= 0) return null
    val breathing = events.filter { it.end in start until start + DAY_MS && it.type !in NOT_EVENTS }.distinct().sortedBy { it.end }.map { it.breathing() }
    val counted = breathing.count { it.kind.counts }
    val all = breathing.takeIf { if (ahi == null) counted > 0 else counted + 1 > ahi * minutes / 60 }
    val machine = moments.filter { it.time * 1000 in start until start + DAY_MS }.distinct().sortedBy { it.time }.takeIf(::fits)
        ?: sessions.sortedBy { it.start }.flatMap { listOf(MachineEvent("maskOn", it.start / 1000), MachineEvent("maskOff", (it.start + it.minutes * MINUTE_MS) / 1000)) }
    val night = CpapNight(
        evening, usageMinutes = minutes, ahi = ahi, apneas = apneas, hypopneas = hypopneas, leak = detail?.leak?.most, apneaSeconds = all?.let(::apnea),
        breathing = all, machine = machine.ifEmpty { null },
    )
    return night.copy(maskTimes = night.mask.size.takeIf { it > 0 })
}

/** What is among the events and is none: a night without any, and the beginning and the end of a time of breathing in waves. */
private val NOT_EVENTS = setOf(1, 8, 9)

/** Whether these [moments] have the mask on for as long as the day says, but for the seconds of each time it went on. */
private fun AirSenseDay.fits(moments: List<MachineEvent>): Boolean {
    val mask = CpapNight(evening, machine = moments).mask
    val worn = mask.sumOf { span -> (span.end ?: return false) - span.start }
    return mask.isNotEmpty() && abs(worn - minutes * 60L) <= 60L * (1 + maxOf(mask.size, sessions.size))
}

/** How long all the apneas lasted, in seconds. Null when one of them doesn't say. */
private fun apnea(events: List<BreathingEvent>): Int? =
    events.filter { it.kind == Kind.OBSTRUCTIVE || it.kind == Kind.CENTRAL || it.kind == Kind.APNEA }.sumOf { it.length ?: return null }

/**
 * The night minute by minute. What the [log] of each minute has of it, but for what is [doubtful]: that comes from the [finer] logs, when they
 * have it.
 */
public fun AirSenseDay.byMinute(log: List<SignalRun<MinuteSignal>>, finer: List<SignalRun<AirSenseSignal>> = emptyList()): List<CpapMinute> {
    val signals = MinuteSignal.entries.associateWith { signal ->
        val told = log.filter { it.signal == signal }.takeIf(::fits)?.flatMap { run -> run.counts.indices.map { run.timeOf(it) to run.value(it) } }
        val runs = finer.filter { it.signal == signal.finer }
        (told ?: runs.flatMap { run -> run.counts.indices.groupBy { it * run.interval / MINUTE_MS }.map { (nth, inside) -> run.start + nth * MINUTE_MS to inside.map(run::value).average() } })
            .filter { (time, _) -> isOf(time) }.associate { (time, value) -> Math.floorDiv(time, MINUTE_MS) * 60 to Math.round(value * 100) / 100.0 }
    }
    fun at(signal: MinuteSignal, time: Long) = signals.getValue(signal)[time]
    return signals.values.flatMap { it.keys }.distinct().sorted().map { time ->
        CpapMinute(
            time, at(MinuteSignal.INSPIRATORY_PRESSURE, time), at(MinuteSignal.EXPIRATORY_PRESSURE, time), at(MinuteSignal.LEAK, time),
            at(MinuteSignal.BREATHS, time), at(MinuteSignal.VENTILATION, time),
        )
    }
}

/**
 * The signals of the [log] of each minute that aren't what the machine added up of this day. How that log counts comes from what others found
 * in the machine's own program, and no real page was there to prove it: a night that adds up is the proof.
 */
public fun AirSenseDay.doubtful(log: List<SignalRun<MinuteSignal>>): List<MinuteSignal> =
    log.filter { run -> isOf(run.start) }.groupBy { it.signal }.filterValues { !fits(it) }.keys.sorted()

/** The finer logs that stand in for what the [log] of each minute doesn't have of this day, or has in a [doubtful] way. */
public fun AirSenseDay.wants(log: List<SignalRun<MinuteSignal>>): List<AirSenseSignal> =
    MinuteSignal.entries.mapNotNull { signal -> signal.finer?.takeUnless { fits(log.filter { it.signal == signal }) } }

private fun AirSenseDay.isOf(time: Long) = time in start until start + DAY_MS

/** Whether these [runs], all of one signal, go as the day says that it went, for half of the time and for 95 % of it. */
@JvmName("fitsRuns")
private fun AirSenseDay.fits(runs: List<SignalRun<MinuteSignal>>): Boolean {
    val signal = runs.firstOrNull()?.signal ?: return false
    val values = runs.flatMap { run -> run.counts.indices.filter { isOf(run.timeOf(it)) }.map(run::value) }.sorted()
    val told = spread(signal)
    val median = told?.median
    val most = told?.most
    if (median == null || most == null || values.size * runs.first().interval < minutes * MINUTE_MS / 2) return false
    fun below(part: Double) = values[(values.lastIndex * part).toInt()]
    return abs(below(0.5) - median) <= signal.slack && abs(below(0.95) - most) <= maxOf(2 * signal.slack, most * 0.4)
}

private fun AirSenseDay.spread(signal: MinuteSignal): Spread? = when (signal) {
    MinuteSignal.LEAK -> detail?.leak
    MinuteSignal.INSPIRATORY_PRESSURE -> detail?.inspiratory
    MinuteSignal.EXPIRATORY_PRESSURE -> detail?.expiratory
    MinuteSignal.BREATHS -> detail?.breaths
    MinuteSignal.VENTILATION -> detail?.ventilation
}

/** How far the middle of the minutes may be from that of the day, which goes by each breath. */
private val MinuteSignal.slack: Double
    get() = when (this) {
        MinuteSignal.LEAK -> 3.6
        MinuteSignal.INSPIRATORY_PRESSURE, MinuteSignal.EXPIRATORY_PRESSURE -> 1.0
        MinuteSignal.BREATHS -> 2.0
        MinuteSignal.VENTILATION -> 1.5
    }

/** The same signal every two seconds, which real pages have proven. */
private val MinuteSignal.finer: AirSenseSignal?
    get() = when (this) {
        MinuteSignal.LEAK -> AirSenseSignal.LEAK
        MinuteSignal.INSPIRATORY_PRESSURE -> AirSenseSignal.INSPIRATORY_PRESSURE
        else -> null
    }
