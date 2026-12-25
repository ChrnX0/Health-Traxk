package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.Span
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.round

/** Five minutes of a night, from [start] to [end] (Unix seconds), and whether the beats carry the [sign] of pauses in the breathing there. */
public data class PauseStretch(val start: Long, val end: Long, val sign: Boolean)

/** Where in one night the beats carry the sign of pauses in the breathing. The counts are safe to log; the signs are not. */
public data class PauseNight(
    /** The stretches whose beats were clear enough to tell, oldest first. */
    val stretches: List<PauseStretch>,
    /** How many stretches were slept through for at least half of their time, clear or not. */
    val due: Int,
) {
    /** The parts of the night with the sign: stretches that have it and touch are one. */
    public val signs: List<Span>
        get() = stretches.filter { it.sign }.fold(emptyList()) { parts, next ->
            val last = parts.lastOrNull()
            if (last?.end == next.start) parts.dropLast(1) + Span(last.start, next.end) else parts + Span(next.start, next.end)
        }

    /** Whether over a quarter of the clear stretches have the sign: only 1 did of the 105 people with fewer than 5 pauses an hour on whom this was tried. */
    public val many: Boolean get() = stretches.count { it.sign } * 4 > stretches.size

    /** The clear stretch that [time] (Unix s) falls in. A pause belongs to the one in which it ended, as when this was tried. */
    public fun at(time: Long): PauseStretch? = stretches.firstOrNull { time in it.start until it.end }
}

/**
 * Where in a night the beats of the band's all-day sleep file carry the sign of pauses in the breathing (spec-hrv-vo2-load.md §8.4). The heart slows
 * down while the breathing stands still and speeds up when the air comes back (Guilleminault et al. 1984, Lancet 1:126-131), so that pauses one
 * after the other make the time between the beats swing. The method is this app's own, and no other app's code went into it.
 *
 * Steps:
 * 1. The beats that [NightlyHrv] would count, from falling asleep to the last waking up, joined by a line that is read twice a second. Between beats
 *    more than 5 s apart there is no line.
 * 2. What counts is how far the line stands from its mean in the two minutes around, and how large that is beside the rest of the same night.
 * 3. [PauseNetwork] says how many pauses it expects to end in each ten seconds. It learnt that from 834 recorded nights with every pause noted.
 * 4. Five minutes, counted from falling asleep, have the sign when the pauses expected there would make [SIGN_FROM] or more in an hour of sleep. Those
 *    with less than half of the line say nothing. Those awake for over half of the time aren't read.
 *
 * Tried once on 134 people whom it had not seen, with the errors of a band's sensor put into their beats: 3 of 100 stretches without a pause had the
 * sign, 28 of 100 with three to five pauses, and 46 of 100 with more. With 15 pauses an hour or more, 9 of 10 stretches with the sign held a pause;
 * with fewer than 5, 3 of 10. So a night with few signs may still be full of pauses. Which half of a night had more of them it told in 3 of 4 cases,
 * too few to hold one night against another. Never tried on a band's own beats beside noted pauses.
 */
public object NightPauses {
    public const val STRETCH_S: Long = 300

    /** Fewer clear stretches than this, half an hour, don't describe a night. This app's choice, as for [NightBreathing.MIN_WINDOWS]. */
    public const val MIN_STRETCHES: Int = 6

    /** Pauses an hour. Chosen before the test, on the nights that the network learnt from, so that few stretches without a pause get the sign. */
    private const val SIGN_FROM = 30.0

    private const val POINT_MS = 500L
    private const val HOLE_MS = 5_000L

    /** How many points of the line are in a step of the network, and how many steps are in a stretch. */
    private const val POINTS = 20
    private const val STEPS = 30
    private const val STEP_S = STRETCH_S / STEPS

    /** The mean that the line is held against takes this many points on each side, and the distance is counted in twentieths, up to so many. */
    private const val AROUND = 120
    private const val UNIT = 0.05
    private const val FURTHEST = 8.0

    /** How large the swings of a night are: two thirds of its points lie nearer than that. Not told from fewer points than these. */
    private const val NEARER = 0.68
    private const val FEWEST_POINTS = 1_000

    /** How much of the sleep could be read: [clear] of the [due] stretches. */
    public fun quality(clear: Int, due: Int): MetricQuality = MetricQuality.of(if (due > 0) clear * 100 / due else 0, clear, minimum = MIN_STRETCHES)

    /** The night from [start] to [end] (Unix s) by the beats in [rr], where the [segments] say that the person slept, or all of it when there are none. */
    public fun compute(rr: RrIntervals, start: Long, end: Long, segments: List<SleepSegment>): PauseNight {
        val read = read(rr, start, end, segments)
        return PauseNight(read.mapNotNull { (at, rate) -> rate?.let { PauseStretch(at, at + STRETCH_S, it >= SIGN_FROM) } }, read.size)
    }

    /**
     * A stretch that was slept through, from [start], and the pauses an hour that the network expects by it: null where the beats aren't clear.
     * The number is wrong too often to be told to anybody: of one person with over 15 pauses an hour and one with fewer, it was higher for the first in
     * 79 of 100 pairs, where a coin has 50.
     */
    internal data class Read(val start: Long, val rate: Double?)

    internal fun read(rr: RrIntervals, start: Long, end: Long, segments: List<SleepSegment>): List<Read> {
        val asleep = segments.filter { it.stage in SleepBeats.ASLEEP }
        if (asleep.isEmpty() && segments.isNotEmpty()) return emptyList()
        val from = maxOf(start, asleep.minOfOrNull { it.start } ?: start)
        val to = minOf(end, asleep.maxOfOrNull { it.end } ?: end)
        val steps = ((to - from) / STEP_S).toInt()
        val stretches = steps / STEPS
        if (stretches <= 0) return emptyList()

        val slept = BooleanArray(steps) { segments.isEmpty() }
        fun step(time: Long) = round((time - from).toDouble() / STEP_S).toInt().coerceIn(0, steps)
        for (segment in asleep) slept.fill(true, step(segment.start), maxOf(step(segment.start), step(segment.end)))

        val judge = SleepBeats(rr, start, end, segments)
        val beats = (0 until rr.size).filter { rr.timesMs[it] > from * 1000 && rr.timesMs[it] <= to * 1000 && judge.normal(it) }.sortedBy { rr.timesMs[it] }
        val line = Line(LongArray(beats.size) { rr.timesMs[beats[it]] - from * 1000 }, DoubleArray(beats.size) { ln(rr.intervalsMs[beats[it]] / 1000.0) }, steps * POINTS)
        val ends = PauseNetwork.ends(line.seen())

        return (0 until stretches).mapNotNull { stretch ->
            val own = stretch * STEPS until (stretch + 1) * STEPS
            val time = own.count { slept[it] }
            if (time * 2 < STEPS) return@mapNotNull null
            val lined = (own.first * POINTS until (own.last + 1) * POINTS).count { line.known[it] }
            val clear = lined * 2 >= STEPS * POINTS
            Read(from + stretch * STRETCH_S, if (clear) own.sumOf { if (slept[it]) ends[it].toDouble() else 0.0 } * 3600 / (time * STEP_S) else null)
        }
    }

    /** The line through the beats [at] so many ms from its beginning, each as [high] as the logarithm of its interval, read at [size] points. */
    private class Line(at: LongArray, high: DoubleArray, private val size: Int) {
        val known = BooleanArray(size)
        private val height = DoubleArray(size)

        init {
            var next = 0
            for (point in 0 until size) {
                val time = point * POINT_MS
                while (next < at.size && at[next] < time) next++
                if (next == 0 || next == at.size) continue
                val apart = at[next] - at[next - 1]
                if (apart > HOLE_MS) continue
                known[point] = true
                height[point] = high[next - 1] + (high[next] - high[next - 1]) * (time - at[next - 1]) / apart
            }
        }

        /** What the network is shown: how far each point stands from the mean around it, beside the night's own swings; where there is no line; and how large the swings are. */
        fun seen(): Array<FloatArray> {
            val sum = DoubleArray(size + 1)
            val count = IntArray(size + 1)
            for (point in 0 until size) {
                sum[point + 1] = sum[point] + height[point]
                count[point + 1] = count[point] + if (known[point]) 1 else 0
            }
            val far = DoubleArray(size) { point ->
                if (!known[point]) return@DoubleArray 0.0
                val first = maxOf(point - AROUND, 0)
                val end = minOf(point + AROUND + 1, size)
                ((height[point] - (sum[end] - sum[first]) / (count[end] - count[first])) / UNIT).coerceIn(-FURTHEST, FURTHEST)
            }
            val swings = swings(far)
            return arrayOf(
                FloatArray(size) { (far[it] / swings).toFloat() },
                FloatArray(size) { if (known[it]) 0f else 1f },
                FloatArray(size) { ln(swings).toFloat() },
            )
        }

        private fun swings(far: DoubleArray): Double {
            val sizes = far.indices.filter { known[it] }.map { abs(far[it]) }.sorted()
            if (sizes.size <= FEWEST_POINTS) return 1.0
            val place = NEARER * (sizes.size - 1)
            val below = place.toInt()
            return sizes[below] + (place - below) * (sizes[minOf(below + 1, sizes.lastIndex)] - sizes[below]) + UNIT
        }
    }
}
