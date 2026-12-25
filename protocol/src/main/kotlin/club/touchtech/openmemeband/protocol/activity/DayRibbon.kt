package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign

/**
 * One day as a continuous ribbon: colour is the heart rate against the user's own normal, width is
 * movement, height is sleep depth, and it breaks where nothing was read. [Moment]s are the same day
 * as a plain list, so both can be shown side by side.
 */
public object DayRibbon {
    public const val SLOT_SECONDS: Long = 600L

    public data class Reading(val time: Long, val hr: Int?, val steps: Int?, val activeKcal: Int?)

    public data class Span(val start: Long, val end: Long)

    /** [asleepMin] leaves out the time awake; null when the band gave no stages. */
    public data class Night(val start: Long, val end: Long, val nap: Boolean, val stages: List<SleepSegment>, val asleepMin: Int? = null)

    /**
     * Ten minutes of the day.
     * [pulse] is -1 (well below normal) to 1 (well above), null when unknown.
     * [movement] is 0 to 1. [depth] is null when awake, else 1 (awake in bed) down to -1 (deep).
     * [read] is false where the band recorded nothing usable: the ribbon breaks there.
     */
    public data class Slot(
        val start: Long,
        val pulse: Double?,
        val movement: Double,
        val depth: Double?,
        val steps: Int,
        val read: Boolean,
        /** The heart rate is far above what this hour usually has, not just on its high side. */
        val high: Boolean = false,
    )

    public enum class MomentKind { SLEEP, NAP, WORKOUT, WALK, PULSE_HIGH, NO_READING }

    /**
     * [steps] is only given for walks. [minutes] is what to say it lasted: a night leaves out the time awake. [missing] is why nothing was
     * read, where a band noted it.
     */
    public data class Moment(
        val kind: MomentKind,
        val start: Long,
        val end: Long,
        val steps: Int = 0,
        val minutes: Int = ((end - start) / 60).toInt(),
        val missing: MissingReadings.Stretch? = null,
    )

    public data class Day(
        val date: LocalDate,
        val start: Long,
        val end: Long,
        val slots: List<Slot>,
        val moments: List<Moment>,
        /** How long each slot lasts: a workout is drawn finer than a day. */
        val step: Long = SLOT_SECONDS,
    ) {
        /** The share of the day with something to draw. */
        val coverage: Double get() = if (slots.isEmpty()) 0.0 else slots.count { it.read }.toDouble() / slots.size

        /** The end of the last ten minutes with a reading: the band may not have been synced since. */
        val readUntil: Long? get() = slots.lastOrNull { it.read }?.let { minOf(end, it.start + step) }

        /** Only what lies between [from] and [to], such as one night. */
        public fun between(from: Long, to: Long): Day = copy(
            start = maxOf(from, start),
            end = minOf(to, end),
            slots = slots.filter { it.start + step > from && it.start < to },
            moments = moments.filter { it.start < to && it.end > from },
        )

        /** The day as it stands at [now]: a stretch that is still open is waiting for a sync, not a gap. */
        public fun until(now: Long): Day {
            if (now >= end) return this
            return copy(
                end = maxOf(now, start),
                slots = slots.filter { it.start < now },
                moments = moments.filter { it.start < now && !(it.kind == MomentKind.NO_READING && it.end > now) },
            )
        }
    }

    /** One reading taken during a workout. [move] is anything that grows with movement, such as the cadence. */
    public data class Effort(val time: Long, val hr: Int?, val move: Int?)

    /**
     * A workout as a ribbon of its own, in about [EFFORT_SLOTS] pieces. Colour is the heart rate against
     * [usualHr], what this sport usually takes from the user (or this workout's own middle without it), and
     * width is the movement against this workout's most, or steady when none was recorded.
     */
    public fun workout(date: LocalDate, start: Long, end: Long, efforts: List<Effort>, usualHr: Int?): Day {
        // Readings a minute apart would leave every other slot of a short workout empty.
        val times = efforts.filter { (it.hr ?: 0) > 0 }.map { it.time }.distinct().sorted()
        val apart = if (times.size > 2) median(times.zipWithNext { a, b -> (b - a).toDouble() }).toLong() else 60L
        val step = maxOf((end - start) / EFFORT_SLOTS, apart, 5L)
        val bySlot = efforts.filter { it.time in start until end }.groupBy { (it.time - start) / step }
        val rates = efforts.mapNotNull { e -> e.hr?.takeIf { it > 0 }?.toDouble() }
        val middle = usualHr?.toDouble() ?: rates.takeIf { it.isNotEmpty() }?.let(::median)
        val most = bySlot.values.mapNotNull { rows -> rows.mapNotNull { it.move }.takeIf { it.isNotEmpty() }?.average() }.maxOrNull()?.takeIf { it > 0 }
        val slots = (0 until (end - start + step - 1) / step).map { i ->
            val rows = bySlot[i].orEmpty()
            val hr = rows.mapNotNull { e -> e.hr?.takeIf { it > 0 }?.toDouble() }.takeIf { it.isNotEmpty() }?.let(::median)
            val moved = rows.mapNotNull { it.move }.takeIf { it.isNotEmpty() }?.average()
            Slot(
                start = start + i * step,
                pulse = if (hr != null && middle != null) ((hr - middle) / EFFORT_SPREAD).coerceIn(-1.0, 1.0) else null,
                movement = if (most == null) STEADY else ((moved ?: 0.0) / most).coerceIn(0.0, 1.0),
                depth = null,
                steps = 0,
                read = hr != null,
            )
        }
        return Day(date, start, end, slots, listOf(Moment(MomentKind.WORKOUT, start, end)), step)
    }

    // --- the user's own normal ---

    /** Median heart rate and its usual spread, for each hour of the day, apart for asleep and awake. */
    public class Normal internal constructor(
        private val asleep: Array<Pair<Double, Double>?>,
        private val awake: Array<Pair<Double, Double>?>,
    ) {
        /** How far [hr] is from normal, from -1 to 1, or null when there is not enough history. */
        public fun compare(hr: Double, hour: Int, sleeping: Boolean): Double? {
            val (median, spread) = (if (sleeping) asleep else awake)[hour] ?: return null
            return ((hr - median) / (2 * spread)).coerceIn(-1.0, 1.0)
        }

        /**
         * Whether [hr] is worth telling: 1 when it is far above the usual, -1 when as far below, and else 0.
         * One in ten ordinary readings is 1.2 spreads up; at this distance it is one in two hundred.
         */
        internal fun far(hr: Double, hour: Int, sleeping: Boolean): Int {
            val (median, spread) = (if (sleeping) asleep else awake)[hour] ?: return 0
            val away = hr - median
            return if (abs(away) >= max(MIN_AWAY, FAR_SPREADS * spread)) sign(away).toInt() else 0
        }
    }

    /**
     * Builds the normal from [history]. An hour borrows from the hours next to it; one with readings
     * from fewer than [MIN_DAYS] days falls back to the whole state, and to nothing without that.
     * Workouts and naps are left out (a nap is neither a night nor an afternoon), and ten minutes count once however often the band measured in them:
     * otherwise someone who trains every evening would have a training heart rate as their normal.
     * The [unusual] days, in epoch days, are left out too, see [PersonalRange.ordinaryDays]. A night belongs to the day it ends on.
     */
    public fun normal(history: List<Reading>, nights: List<Night>, workouts: List<Span>, zone: ZoneId, unusual: Set<Long> = emptySet()): Normal =
        normal(HeartRates.of(history.mapNotNull { r -> r.hr?.let { r.time to it } }), nights, workouts, zone, unusual)

    public fun normal(history: HeartRates, nights: List<Night>, workouts: List<Span>, zone: ZoneId, unusual: Set<Long> = emptySet()): Normal {
        val spans = nights.filter { !it.nap }.map { Span(it.start, it.end) }.sortedBy { it.start }
        val left = (workouts + nights.filter { it.nap }.map { Span(it.start, it.end) }).sortedBy { it.start }
        class Sample(val hour: Int, val day: Long, val hr: Double, val asleep: Boolean)
        val samples = ArrayList<Sample>()
        // Weeks of a reading a minute are tens of thousands: they are gone through once, in order, with one array for the ten minutes at hand.
        var rates = IntArray(16)
        var count = 0
        var slot = 0L
        var night = 0
        fun close() {
            if (count == 0) return
            val time = slot * SLOT_SECONDS + SLOT_SECONDS / 2
            while (night < spans.size && spans[night].end <= time) night++
            val sleep = spans.getOrNull(night)?.takeIf { it.start <= time }
            fun local(at: Long) = Instant.ofEpochSecond(at).atZone(zone)
            val hr = median(DoubleArray(count) { rates[it].toDouble() })
            samples += Sample(local(time).hour, local(sleep?.end ?: time).toLocalDate().toEpochDay(), hr, sleep != null)
            count = 0
        }
        var begun = 0
        var leftUntil = Long.MIN_VALUE
        for (i in 0 until history.size) {
            val time = history.times[i]
            while (begun < left.size && left[begun].start <= time) leftUntil = maxOf(leftUntil, left[begun++].end)
            if (time <= leftUntil) continue
            if (time / SLOT_SECONDS != slot) {
                close()
                slot = time / SLOT_SECONDS
            }
            if (count == rates.size) rates = rates.copyOf(2 * count)
            rates[count++] = history.bpm[i]
        }
        close()
        val ordinary = PersonalRange.ordinaryDays(samples.mapTo(HashSet()) { it.day }, unusual)
        fun table(asleep: Boolean): Array<Pair<Double, Double>?> {
            val state = samples.filter { it.asleep == asleep && it.day in ordinary }
            fun stat(rows: List<Sample>): Pair<Double, Double>? {
                if (rows.size < MIN_SAMPLES || rows.asSequence().distinctBy { it.day }.take(MIN_DAYS).count() < MIN_DAYS) return null
                val median = median(DoubleArray(rows.size) { rows[it].hr })
                return median to max(MIN_SPREAD, 1.4826 * median(DoubleArray(rows.size) { abs(rows[it].hr - median) }))
            }
            val whole = stat(state)
            val byHour = state.groupBy { it.hour }
            return Array(24) { h -> stat(listOf(h + 23, h, h + 1).flatMap { byHour[it % 24].orEmpty() }) ?: whole }
        }
        return Normal(table(asleep = true), table(asleep = false))
    }

    // --- one day ---

    /** From just before the night's sleep (or midnight, whichever is first) until the end of [date]. */
    public fun bounds(date: LocalDate, nights: List<Night>, zone: ZoneId): Span {
        val (midnight, end) = LocalDayWindow.bounds(date, zone)
        val night = nights.filter { !it.nap && it.end > midnight && it.start < midnight && it.end <= end }.minByOrNull { it.start }
        val from = minOf(midnight, night?.let { it.start - LEAD_SECONDS } ?: midnight).coerceAtLeast(midnight - MAX_BEFORE_SECONDS)
        return Span(from - Math.floorMod(from, SLOT_SECONDS), end)
    }

    /** [readings], [nights], [workouts] and [missing], when no band could read, may reach outside the day; only what touches it is used. */
    public fun build(
        date: LocalDate,
        zone: ZoneId,
        readings: List<Reading>,
        nights: List<Night>,
        workouts: List<Span>,
        normal: Normal,
        missing: List<MissingReadings.Stretch> = emptyList(),
    ): Day {
        val (start, end) = bounds(date, nights, zone)
        val rows = readings.filter { it.time in start until end }.sortedBy { it.time }
        val pulses = rows.filter { (it.hr ?: 0) > 0 }.map { it.time to it.hr!! }
        val bridge = bridgeSeconds(pulses.map { it.first })
        val bySlot = rows.groupBy { (it.time - start) / SLOT_SECONDS }
        val raw = (0 until (end - start + SLOT_SECONDS - 1) / SLOT_SECONDS).map { i ->
            val from = start + i * SLOT_SECONDS
            val to = from + SLOT_SECONDS
            val inside = bySlot[i].orEmpty()
            val steps = inside.sumOf { (it.steps ?: 0).coerceAtLeast(0) }
            val kcal = inside.sumOf { ((it.activeKcal ?: 0) - 1).coerceAtLeast(0) }
            val night = nights.firstOrNull { it.start < to - SLOT_SECONDS / 2 && it.end > from + SLOT_SECONDS / 2 }
            val hr = inside.mapNotNull { r -> r.hr?.takeIf { it > 0 }?.toDouble() }.takeIf { it.isNotEmpty() }?.let(::median)
                ?: between(pulses, from + SLOT_SECONDS / 2, bridge)
            val hour = Instant.ofEpochSecond(from + SLOT_SECONDS / 2).atZone(zone).hour
            // Shallower than a night's sleep, a nap is told against the waking hours it interrupts.
            val asleep = night != null && !night.nap
            Slot(
                start = from,
                pulse = hr?.let { normal.compare(it, hour, asleep) },
                movement = if (night != null) 0.0 else max(steps / FULL_STEPS, kcal / FULL_KCAL).pow(0.7).coerceAtMost(1.0),
                depth = night?.let { depth(it, from, to) },
                steps = steps,
                // A zero step count is also what a band on the table reports, so it proves nothing by itself.
                read = hr != null || steps > 0,
                high = hr != null && normal.far(hr, hour, asleep) > 0,
            )
        }
        // A single step or two would make the edge look like a saw.
        val slots = raw.mapIndexed { i, s ->
            if (s.depth != null) return@mapIndexed s
            val near = listOfNotNull(raw.getOrNull(i - 1), raw.getOrNull(i + 1)).filter { it.read && it.depth == null }
            s.copy(movement = (2 * s.movement + near.sumOf { it.movement }) / (2 + near.size))
        }
        return Day(date, start, end, slots, moments(start, end, slots, nights, workouts, missing))
    }

    /** Readings this far apart still count as continuous: the band may measure every 1, 10 or 30 minutes. */
    private fun bridgeSeconds(all: List<Long>): Long {
        // Workouts are measured every minute whatever the setting, so they count as one reading per slot.
        val times = all.distinctBy { it / SLOT_SECONDS }
        if (times.size < 3) return MIN_BRIDGE
        val usual = median(times.zipWithNext { a, b -> (b - a).toDouble() })
        return (usual * 3).toLong().coerceIn(MIN_BRIDGE, MAX_BRIDGE)
    }

    private fun between(pulses: List<Pair<Long, Int>>, at: Long, bridge: Long): Double? {
        val found = pulses.binarySearch { it.first.compareTo(at) }
        if (found >= 0) return pulses[found].second.toDouble()
        val after = pulses.getOrNull(-found - 1) ?: return null
        val before = pulses.getOrNull(-found - 2) ?: return null
        if (after.first - before.first > bridge) return null
        val share = (at - before.first).toDouble() / (after.first - before.first)
        return before.second + (after.second - before.second) * share
    }

    private fun depth(night: Night, from: Long, to: Long): Double {
        var weight = 0L
        var sum = 0.0
        night.stages.forEach { s ->
            val shared = minOf(s.end, to) - maxOf(s.start, from)
            if (shared > 0) {
                weight += shared
                sum += shared * when (s.stage) {
                    SleepStage.AWAKE, SleepStage.OUT_OF_BED -> 1.0
                    SleepStage.REM -> 0.35
                    SleepStage.LIGHT, SleepStage.SLEEPING -> -0.25
                    SleepStage.DEEP -> -1.0
                }
            }
        }
        return if (weight == 0L) -0.25 else sum / weight
    }

    private fun moments(start: Long, end: Long, slots: List<Slot>, nights: List<Night>, workouts: List<Span>, missing: List<MissingReadings.Stretch>): List<Moment> {
        val result = mutableListOf<Moment>()
        nights.filter { it.start < end && it.end > start }.forEach {
            val kind = if (it.nap) MomentKind.NAP else MomentKind.SLEEP
            result += Moment(kind, it.start, it.end, minutes = it.asleepMin ?: ((it.end - it.start) / 60).toInt())
        }
        val trained = workouts.filter { it.start < end && it.end > start }
        trained.forEach { result += Moment(MomentKind.WORKOUT, it.start, it.end) }
        fun training(s: Slot) = trained.any { it.start < s.start + SLOT_SECONDS && it.end > s.start }
        fun runs(minimum: Int, test: (Slot) -> Boolean): List<List<Slot>> {
            val found = mutableListOf<MutableList<Slot>>()
            var open = false
            slots.forEach { s ->
                if (test(s)) {
                    if (open) found.last() += s else found += mutableListOf(s)
                    open = true
                } else {
                    open = false
                }
            }
            return found.filter { it.size >= minimum }
        }
        fun List<Slot>.to(kind: MomentKind, steps: Int = 0) = Moment(kind, first().start, minOf(end, last().start + SLOT_SECONDS), steps)
        runs(1) { it.steps >= WALK_STEPS && !training(it) }.forEach { result += it.to(MomentKind.WALK, it.sumOf(Slot::steps)) }
        runs(2) { it.high && it.steps < WALK_STEPS && !training(it) }.forEach { result += it.to(MomentKind.PULSE_HIGH) }
        val breaks = runs(1) { !it.read }.map { it.to(MomentKind.NO_READING) }
        val known = missing.filter { why -> breaks.any { it.start < why.end && it.end > why.start } }.sortedBy { it.start }
        known.forEach { result += Moment(MomentKind.NO_READING, maxOf(it.start, start), minOf(it.end, end), missing = it) }
        breaks.forEach { gap ->
            // What is left of it before, between and after what is known.
            val ends = listOf(gap.start) + known.map { it.end.coerceIn(gap.start, gap.end) }
            val starts = known.map { it.start.coerceIn(gap.start, gap.end) } + gap.end
            ends.zip(starts).filter { (from, to) -> to - from >= GAP_SECONDS }.forEach { (from, to) -> result += Moment(MomentKind.NO_READING, from, to) }
        }
        return result.sortedWith(compareBy({ it.start }, { it.kind }))
    }

    internal fun median(values: List<Double>): Double = median(values.toDoubleArray())

    /** Puts [values] in order to find it. */
    private fun median(values: DoubleArray): Double {
        values.sort()
        val mid = values.size / 2
        return if (values.size % 2 == 1) values[mid] else (values[mid - 1] + values[mid]) / 2
    }

    private const val EFFORT_SLOTS = 90

    /** bpm away from the usual of the sport that count as fully above or below it. */
    private const val EFFORT_SPREAD = 25.0

    /** Width of a workout without movement readings. */
    private const val STEADY = 0.45

    private const val MIN_DAYS = 5
    private const val MIN_SAMPLES = 20

    /** bpm. A very steady history would otherwise paint every beat as unusual. */
    private const val MIN_SPREAD = 4.0
    private const val MIN_BRIDGE = 45 * 60L
    private const val MAX_BRIDGE = 95 * 60L
    private const val LEAD_SECONDS = 20 * 60L
    private const val MAX_BEFORE_SECONDS = 6 * 3600L

    /** Steps and active kcal in ten minutes that fill the ribbon's width. */
    private const val FULL_STEPS = 1200.0
    private const val FULL_KCAL = 90.0
    private const val WALK_STEPS = 500

    /** What makes a heart rate worth a line of its own: this many usual spreads from the hour's median, and at least this many bpm. */
    private const val FAR_SPREADS = 2.5
    private const val MIN_AWAY = 12.0

    /** Nobody asks about a shorter break, unless it is known why. */
    private const val GAP_SECONDS = 3600L
}
