package club.touchtech.openmemeband.protocol.activity

import kotlin.math.sqrt

/**
 * One night's HRV. [rmssdMs] is null when too few windows were clean, when too few beats followed one another, or when the heart was [tooSteady].
 * The counts are safe to log; the value is not.
 */
public data class HrvNight(
    val rmssdMs: Double?,
    /** 5-minute windows of asleep time that hold any beats. */
    val windows: Int,
    /** Windows clean enough to count. */
    val used: Int,
    /** Beats during asleep time, and how many of them passed the filters. */
    val beats: Int,
    val clean: Int,
    /** The way through the night: the start of each window that counts (Unix s), and the RMSSD (ms) of the quarter of an hour around it. */
    val cleanWindows: Map<Long, Double> = emptyMap(),
    /** The windows are enough, but from one beat to the next the heart varied less than the band can tell from its own error. */
    val tooSteady: Boolean = false,
)

/**
 * Nightly RMSSD from the band's sleep RR intervals (spec-hrv-vo2-load.md §8.3). Written from the
 * published method, not from any other app's code.
 *
 * RMSSD, the root mean square of successive differences between normal beat-to-beat intervals, is
 * defined in the Task Force of the ESC and NASPE (1996), "Heart rate variability: standards of
 * measurement…", Circulation 93:1043, with 5-minute recordings as the standard short-term length.
 * Like common nightly HRV apps, we take that 5-minute RMSSD over many windows of the night and
 * summarise them into one number.
 *
 * Steps:
 * 1. Keep intervals within [MIN_RR_MS]–[MAX_RR_MS] (30–200 bpm); anything else is a missed or
 *    split beat.
 * 2. Drop a beat that differs from the beat before it by more than [MAX_CHANGE] of that beat (the
 *    usual 20 % rule for ectopic beats and artefacts). Only beats that follow on directly are
 *    compared; after a gap the first beat is judged on its range alone.
 * 3. Only beats during asleep stages count (light, deep, REM or plain "asleep"); with no stages
 *    the whole session counts. Awake time therefore just lowers a window's coverage.
 * 4. Cut the session into 5-minute windows from its start. A window counts when its clean beats
 *    span at least [MIN_COVERAGE] of it and give at least [MIN_DIFFS] successive differences,
 *    each between adjacent clean beats.
 * 5. Read in the night itself how much of the differences is the band's own error, and take it off
 *    the mean of their squares ([BeatNoise]). The steps of 40 ms in which the Band 10 keeps the
 *    beats alone turn an RMSSD of 25 ms into 38.
 * 6. The night's value comes from the **median** window, given at least [MIN_WINDOWS] of them (an
 *    hour of clean data). The median, not the mean: without the band's per-window signal quality
 *    we can't spot every noisy stretch (movement, loose strap), the windows are right-skewed, and
 *    a few bad ones move a mean far more than a median.
 * 7. A single window is too short to be told alone once the band's part is off, so the way through
 *    the night takes each together with the one before and the one after, where these count.
 *
 * What is left has to be at least [LEAST] of what the band shows, or there is no number: it would be
 * chance. This is wrist pulse-rate variability (PPG), not ECG HRV: fine for a nightly figure and its
 * trend, not for a single short reading. How far off it is, on nights with an ECG, is in the spec.
 */
public object NightlyHrv {
    /**
     * The number of this account. One more whenever a change moves the figures: the app then works out the stored nights again, for two accounts must
     * never stand side by side. The first left the band's own error in, and told 45 ms of a heart that varies by 30.
     */
    public const val ACCOUNT: Int = 2
    public const val WINDOW_S: Long = 300
    public const val MIN_RR_MS: Int = 300
    public const val MAX_RR_MS: Int = 2000
    public const val MAX_CHANGE: Double = 0.20
    public const val MIN_COVERAGE: Double = 0.60
    public const val MIN_DIFFS: Int = 50
    public const val MIN_WINDOWS: Int = 12
    private const val LEAST = 0.05

    /** The steps in ms, wider than the 10 in which a file is written, that a band may keep the beats in, and how many intervals have to fall on one of them. */
    private val STEPS = listOf(40, 20)
    private const val ON_STEP = 0.99

    private class Window {
        val differences = Differences()
        var lastedMs = 0L
        val counts: Boolean get() = lastedMs >= MIN_COVERAGE * WINDOW_S * 1000 && differences.count[0] >= MIN_DIFFS
    }

    /**
     * The night's RMSSD over [start, end) (Unix s) from [rr], counting only asleep [segments] when
     * there are any.
     */
    public fun compute(rr: RrIntervals, start: Long, end: Long, segments: List<SleepSegment>): HrvNight {
        val judge = SleepBeats(rr, start, end, segments)
        val windows = sortedMapOf<Long, Window>()
        val differences = DoubleArray(rr.size)
        val onStep = IntArray(STEPS.size)
        var beats = 0
        var clean = 0
        // The window of the beat before, if that one was asleep and clean, and how many differences in a row came up to here.
        var before: Window? = null
        var row = 0
        for (i in 0 until rr.size) {
            val window = if (judge.asleep(i)) windows.getOrPut((rr.timesMs[i] / 1000 - start) / WINDOW_S, ::Window) else null
            if (window != null) beats++
            val counted = window?.takeIf { judge.normal(i) }
            if (counted != null) {
                clean++
                counted.lastedMs += rr.intervalsMs[i]
                for (s in STEPS.indices) if (rr.intervalsMs[i] % STEPS[s] == 0) onStep[s]++
            }
            if (counted != null && counted === before && judge.follows(i)) {
                differences[i] = (rr.intervalsMs[i] - rr.intervalsMs[i - 1]).toDouble()
                counted.differences.add(differences, i, ++row)
            } else {
                row = 0
            }
            before = counted
        }
        val used = windows.filterValues { it.counts }.mapValues { it.value.differences }
        val none = HrvNight(null, windows.size, used.size, beats, clean)
        if (used.size < MIN_WINDOWS) return none
        val step = STEPS.filterIndexed { s, _ -> onStep[s] >= ON_STEP * clean }.firstOrNull() ?: 10
        val noise = BeatNoise.read(used.values.toList(), step) ?: return none
        fun rmssd(square: Double) = (square - noise).takeIf { it >= LEAST * square }?.let(::sqrt)
        val night = rmssd(median(used.values.map { it.square })) ?: return none.copy(tooSteady = true)
        val series = used.keys.mapNotNull { w ->
            val near = (w - 1..w + 1).mapNotNull(used::get)
            rmssd(near.sumOf { it.sum[0] } / near.sumOf { it.count[0] })?.let { start + w * WINDOW_S to it }
        }
        return none.copy(rmssdMs = night, cleanWindows = series.toMap())
    }

    internal fun median(values: List<Double>): Double {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }
}
