package club.touchtech.openmemeband.protocol.activity

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The breaths a minute in a stretch of a night, from [start] to [end] (Unix seconds). */
public data class BreathingStretch(val start: Long, val end: Long, val rate: Double)

/** One night's breathing, in breaths a minute. The counts are safe to log; the rates are not. */
public data class BreathingNight(
    /** The middle of the clear windows. Null, as [low] and [high], when they are too few to speak for the night ([NightBreathing.quality]). */
    val rate: Double?,
    /** Between these two was the breathing in eight tenths of them. The very slowest and fastest window is as often an error as a fact. */
    val low: Double?,
    val high: Double?,
    /** 5-minute windows of asleep time that hold any beats. */
    val windows: Int,
    /** Windows whose breathing was clear. */
    val used: Int,
    /** Those, each with its rate, oldest first. */
    val stretches: List<BreathingStretch> = emptyList(),
)

/**
 * How fast someone breathed through a night, from the time between the beats of the band's all-day sleep file (spec-hrv-vo2-load.md §8.3). The
 * heart quickens a little as we breathe in and slows as we breathe out, so the time between beats sways at the pace of the breathing.
 * Written from published descriptions of that (Natarajan et al. 2021, npj Digital Medicine 4:136), not from any other app's code.
 *
 * Steps:
 * 1. The beats that [NightlyHrv] would count, in the same windows of 5 minutes. One is read when its beats span at least [MIN_COVERAGE] of it.
 * 2. How strong each pace of sway is, from 0.04 to 0.5 a second: the mean of nine spectra of a minute each, taken at the times of the beats
 *    themselves, as they come unevenly.
 * 3. A pace can be the breathing from 7.8 to 30 a minute, and up to half the heart rate, beyond which a sway can't be told from a slower one. What
 *    counts is how far it stands above both of its sides, for the heart sways more the slower the pace, breathing or not.
 * 4. The breathing is the way through the night that stands highest, where a jump from one window to the next has its price.
 * 5. A window is clear when its breathing stands out by [CLEAR], together with the windows beside it. The others say nothing, and aren't guessed.
 *
 * Measured against the breathing itself on public recordings of 89 people, asleep and at rest: over the clear windows of the 42 that the method was
 * not chosen on it was off by 0.35 a minute on average, by 0.37 with the errors of a band's sensor put in, and by more than 1 in 7 windows of 100.
 * Deep sleep is read best and REM worst. A slower breathing than 8 a minute can't be told, nor one above half the heart rate.
 */
public object NightBreathing {
    public const val WINDOW_S: Long = NightlyHrv.WINDOW_S

    /** Fewer clear windows than this, half an hour, don't describe a night. This app's choice. */
    public const val MIN_WINDOWS: Int = 6

    private const val MIN_COVERAGE = NightlyHrv.MIN_COVERAGE

    /** The spectra of a window: a minute each, the next one half a minute later. */
    private const val PIECE_S = 60
    private const val PIECES = 9
    private const val MIN_BEATS = 20
    private const val MIN_PIECES = 4

    /** Paces are counted in steps of this many a second. The first and last whose strength is measured, and those that can be breathing. */
    private const val STEP_HZ = 0.005
    private const val SLOWEST = 8
    private const val FASTEST = 100
    private const val FIRST = 26

    /** How far away, in steps, are the two sides that a pace is held against. */
    private const val SIDE = 12

    /** What a jump of one step costs, and the most that any jump does. */
    private const val JUMP = 1.0
    private const val MAX_JUMP = 6.0
    private const val CLEAR = 0.8

    /** How much of the sleep had its breathing clear: [used] of its [windows]. */
    public fun quality(used: Int, windows: Int): MetricQuality =
        MetricQuality.of(if (windows > 0) used * 100 / windows else 0, used, minimum = MIN_WINDOWS)

    /** The breathing over [start, end) (Unix s) from [rr], counting only asleep [segments] when there are any. */
    public fun compute(rr: RrIntervals, start: Long, end: Long, segments: List<SleepSegment>): BreathingNight {
        val judge = SleepBeats(rr, start, end, segments)
        val asleep = (0 until rr.size).filter(judge::asleep)
        val windows = asleep.mapTo(HashSet()) { (rr.timesMs[it] - start * 1000) / (WINDOW_S * 1000) }.size
        val normal = asleep.filter(judge::normal).sortedBy { rr.timesMs[it] }
        val beats = Beats(
            DoubleArray(normal.size) { (rr.timesMs[normal[it]] - start * 1000) / 1000.0 },
            DoubleArray(normal.size) { rr.intervalsMs[normal[it]].toDouble() },
        )
        val count = ((end - start + WINDOW_S - 1) / WINDOW_S).toInt().coerceAtLeast(0)
        val heights = (0 until count).mapNotNull { w -> beats.heights(w * WINDOW_S.toDouble())?.let { w to it } }.toMap()
        val stretches = wayThrough(heights).mapNotNull { (w, pace) ->
            val from = start + w * WINDOW_S
            rate(heights, w, pace)?.let { BreathingStretch(from, minOf(from + WINDOW_S, end), it) }
        }
        val rates = stretches.map { it.rate }.sorted()
        fun figure(share: Double) = if (quality(rates.size, windows).usable) (percentile(rates, share) * 10).roundToInt() / 10.0 else null
        return BreathingNight(figure(0.5), figure(0.1), figure(0.9), windows, rates.size, stretches)
    }

    /** When each beat came, in seconds from the start of the sleep, and the ms since the one before. */
    private class Beats(private val at: DoubleArray, private val ms: DoubleArray) {
        /** How far each pace that can be breathing stands above its sides in the window that begins at [from]. Null with too few beats, NaN where it can't be told. */
        fun heights(from: Double): DoubleArray? {
            val first = first(from)
            val end = first(from + WINDOW_S)
            if (!covers(first, end, WINDOW_S.toInt())) return null
            val strength = DoubleArray(FASTEST - SLOWEST + 1)
            var pieces = 0
            for (piece in 0 until PIECES) {
                val begin = from + piece * PIECE_S / 2
                val a = first(begin)
                val b = first(begin + PIECE_S)
                if (b - a < MIN_BEATS || !covers(a, b, PIECE_S)) continue
                addSpectrum(strength, a, b, begin)
                pieces++
            }
            if (pieces < MIN_PIECES) return null
            val log = DoubleArray(strength.size) { ln(strength[it] / pieces + 1e-9) }
            val halfTheHeartRate = floor(500 * (end - first) / sum(first, end) / STEP_HZ + 1e-9).toInt()
            val heights = DoubleArray(FASTEST - FIRST + 1) { Double.NaN }
            for (pace in FIRST..minOf(FASTEST, halfTheHeartRate)) {
                val i = pace - SLOWEST
                val below = maxOf(i - SIDE, 0)
                val above = minOf(i + SIDE, log.lastIndex)
                val share = (i - below).toDouble() / (above - below)
                heights[pace - FIRST] = log[i] - ((1 - share) * log[below] + share * log[above])
            }
            val middle = NightlyHrv.median(heights.filterNot { it.isNaN() })
            return DoubleArray(heights.size) { heights[it] - middle }
        }

        /** Adds the strength of each pace of sway in the beats from [a] until [b], the minute that begins at [begin]. */
        private fun addSpectrum(strength: DoubleArray, a: Int, b: Int, begin: Double) {
            val n = b - a
            val x = DoubleArray(n) { at[a + it] - begin }
            // A drift through the whole minute is no breathing: the line that fits it best is taken off.
            val meanX = x.average()
            val meanMs = sum(a, b) / n
            var over = 0.0
            var under = 0.0
            for (i in 0 until n) {
                over += (x[i] - meanX) * (ms[a + i] - meanMs)
                under += (x[i] - meanX) * (x[i] - meanX)
            }
            val slope = over / under
            val y = DoubleArray(n) { ms[a + it] - meanMs - slope * (x[it] - meanX) }
            // The minute fades in and out (a Hann window), so that its ends make no sway of their own.
            val fade = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * x[it] / PIECE_S) }
            var faded = 0.0
            var size = 0.0
            for (i in 0 until n) {
                faded += fade[i] * y[i]
                size += fade[i] * fade[i]
            }
            val rest = faded / fade.sum()
            val across = DoubleArray(strength.size)
            val along = DoubleArray(strength.size)
            for (i in 0 until n) {
                val z = fade[i] * (y[i] - rest)
                // Each pace is the one before turned a little further: a night takes thousands of sines this way, not millions.
                var c = cos(2 * PI * SLOWEST * STEP_HZ * x[i])
                var s = sin(2 * PI * SLOWEST * STEP_HZ * x[i])
                val stepC = cos(2 * PI * STEP_HZ * x[i])
                val stepS = sin(2 * PI * STEP_HZ * x[i])
                for (k in strength.indices) {
                    across[k] += z * c
                    along[k] += z * s
                    val turned = c * stepC - s * stepS
                    s = s * stepC + c * stepS
                    c = turned
                }
            }
            for (k in strength.indices) strength[k] += (across[k] * across[k] + along[k] * along[k]) / size * PIECE_S / n
        }

        private fun covers(a: Int, b: Int, seconds: Int) = sum(a, b) >= MIN_COVERAGE * seconds * 1000

        private fun sum(a: Int, b: Int): Double {
            var sum = 0.0
            for (i in a until b) sum += ms[i]
            return sum
        }

        /** The first beat at [t] or later. */
        private fun first(t: Double): Int {
            var low = 0
            var high = at.size
            while (low < high) {
                val middle = (low + high) / 2
                if (at[middle] < t) low = middle + 1 else high = middle
            }
            return low
        }
    }

    /** The pace of each window that together stand highest, less what the jumps between them cost. */
    private fun wayThrough(heights: Map<Int, DoubleArray>): Map<Int, Int> {
        if (heights.isEmpty()) return emptyMap()
        val at = heights.keys.toList()
        val worth = heights.values.map { window -> DoubleArray(window.size) { if (window[it].isNaN()) -3.0 else window[it] } }
        var best = worth[0]
        val cameFrom = ArrayList<IntArray>()
        for (w in 1 until worth.size) {
            // After a hole the breathing has had time to change.
            val ease = sqrt((at[w] - at[w - 1]).toDouble())
            val from = IntArray(best.size)
            val next = DoubleArray(best.size)
            for (i in best.indices) {
                var most = Double.NEGATIVE_INFINITY
                for (j in best.indices) {
                    val kept = best[j] - minOf(abs(j - i) * JUMP, MAX_JUMP) / ease
                    if (kept > most) {
                        most = kept
                        from[i] = j
                    }
                }
                next[i] = most + worth[w][i]
            }
            cameFrom += from
            best = next
        }
        val way = IntArray(at.size)
        way[way.lastIndex] = best.indices.maxBy { best[it] }
        for (w in cameFrom.indices.reversed()) way[w] = cameFrom[w][way[w + 1]]
        return at.indices.associate { at[it] to way[it] }
    }

    /** The breaths a minute of window [w], found near [pace] with the help of the windows beside it. Null when they aren't clear. */
    private fun rate(heights: Map<Int, DoubleArray>, w: Int, pace: Int): Double? {
        val helped = DoubleArray(FASTEST - FIRST + 1) { k ->
            var sum = 0.0
            var weight = 0.0
            for ((window, share) in listOf(w - 1 to 0.5, w to 1.0, w + 1 to 0.5)) {
                val height = heights[window]?.get(k) ?: continue
                if (height.isNaN()) continue
                sum += share * height
                weight += share
            }
            if (weight > 0) sum / weight else Double.NaN
        }
        val top = (maxOf(pace - 4, 0)..minOf(pace + 4, helped.lastIndex)).filterNot { helped[it].isNaN() }.maxByOrNull { helped[it] } ?: return null
        if (helped[top] < CLEAR) return null
        // The middle of the whole peak, which is finer than the steps.
        var sum = 0.0
        var weight = 0.0
        for (k in maxOf(top - 6, 0)..minOf(top + 6, helped.lastIndex)) {
            if (helped[k].isNaN()) continue
            val above = maxOf(exp(helped[k]) - 1, 0.0)
            sum += k * above
            weight += above
        }
        return 60 * STEP_HZ * (FIRST + sum / weight)
    }

    /** The value that [share] of the [sorted] ones lie below. */
    private fun percentile(sorted: List<Double>, share: Double): Double {
        val at = share * (sorted.size - 1)
        val below = at.toInt()
        return sorted[below] + (at - below) * (sorted[minOf(below + 1, sorted.lastIndex)] - sorted[below])
    }
}
