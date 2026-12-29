package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.quantile
import kotlin.math.PI
import kotlin.math.cos

/** The differences between one interval and the next in a stretch of beats, and how they follow one another, up to [BeatNoise.LAGS] beats apart. */
internal class Differences {
    /** Of each difference times the one so many beats before it, with no beat missing between them: the sum, and how many there were. */
    val sum = DoubleArray(BeatNoise.LAGS + 1)
    val count = IntArray(BeatNoise.LAGS + 1)

    /** The mean of their squares, in ms²: the RMSSD is its root. */
    val square: Double get() = sum[0] / count[0]

    /** Counts the one at [i] of [all], the last of a [row] of them with no beat missing in between. */
    fun add(all: DoubleArray, i: Int, row: Int) {
        for (lag in 0..minOf(row - 1, BeatNoise.LAGS)) {
            sum[lag] += all[i] * all[i - lag]
            count[lag]++
        }
    }
}

/**
 * How much of what a night's intervals differ by is the band's own error, read in the night itself (spec-hrv-vo2-load.md §8.3).
 *
 * The band puts each beat a little early or late, for two reasons. It looks at the light on the wrist 25 times a second, so a beat lands on the nearest of
 * these looks, up to 20 ms away. And the light itself shows the beat some ms off: 8 ms in 16 people, awake and still, who wore a chest strap too.
 *
 * An error that is each beat's own enters three differences in a row, as 1, −2 and 1 times itself. So it adds six times its variance to the mean of their
 * squares, and makes them jump back and forth from one beat to the next. A sleeping heart is quiet there: it sways with the breath, over a few beats. That is
 * how the two are told apart:
 * 1. How the differences follow one another, over the half of the windows that lies in the middle by their mean square. Movement and odd stretches have no say.
 * 2. Out of that, how strong each pace of sway is, from one in 4 beats to one in 2, against what errors alone would give at that pace. The floor is the level
 *    that a quarter of the paces stay under.
 * 3. The floor holds the band's steps, which are known, the share [LIGHT] of the light's error and the share [HEART] of what the heart itself does.
 * 4. The livelier the heart, the less this says about the light ([UNSURE]). So it is drawn towards what the light usually adds ([USUAL]).
 */
internal object BeatNoise {
    /** Far enough to tell the breath from what jumps from beat to beat. */
    const val LAGS = 24

    /** What the floor holds of the light's error and of the heart's own, on nights whose beats an ECG had too. */
    private const val LIGHT = 0.9
    private const val HEART = 0.2

    /** How far off the light's part can be, in ms²: a share of what the heart does, and never less than so much. */
    private const val UNSURE = 0.15
    private const val UNSURE_LEAST = 100.0

    /** What the light adds on wrists asleep, in ms², and how far that goes from one night or person to another. */
    private const val USUAL = 400.0
    private const val USUAL_SPREAD = 600.0

    /** How many of the differences need the two before them, for an error shows only in three in a row. */
    private const val IN_A_ROW = 0.25

    /** In cycles to a beat, slowest first. */
    private val PACES = DoubleArray(26) { 0.25 + it / 100.0 }

    /** How strong each of them is where there is nothing but errors, one ms² of them. */
    private val ERRORS = DoubleArray(LAGS + 1).also { it[0] = 1.0; it[1] = -2 / 3.0; it[2] = 1 / 6.0 }.let { follow -> PACES.map { strength(follow, it) } }

    /**
     * The band's part of the mean square of the differences in [windows], in ms², when it keeps the beats in steps of [step] ms.
     * Null where too few of the differences follow one another for the light to be told from the heart.
     */
    fun read(windows: List<Differences>, step: Int): Double? {
        // Off by up to half a step to either side, all alike: a variance of step² / 12, and six of them.
        val steps = step * step / 2.0
        val squares = DoubleArray(windows.size) { windows[it].square }.sortedArray()
        val middle = windows.filter { it.square in quantile(squares, 0.25)..quantile(squares, 0.75) }
        if (middle.sumOf { it.count[2] } < IN_A_ROW * middle.sumOf { it.count[0] }) return null
        val follow = DoubleArray(LAGS + 1) { lag -> middle.sumOf { it.sum[lag] } / maxOf(middle.sumOf { it.count[lag] }, 1) }
        val floor = quantile(DoubleArray(PACES.size) { strength(follow, PACES[it]) / ERRORS[it] }.sortedArray(), 0.25)
        // By chance it can come out under nothing. It counts as it is, for by chance it comes out too high as often.
        val seen = (floor - steps - HEART * (follow[0] - steps)) / (LIGHT - HEART)
        var light = maxOf(seen, 0.0)
        repeat(2) {
            val heart = maxOf(quantile(squares, 0.5) - steps - light, 0.0)
            val sure = 1 / (UNSURE * heart * (UNSURE * heart) + UNSURE_LEAST * UNSURE_LEAST)
            val usual = 1 / (USUAL_SPREAD * USUAL_SPREAD)
            light = maxOf((seen * sure + USUAL * usual) / (sure + usual), 0.0)
        }
        return steps + light
    }

    /** How strong a sway of [pace] is in differences that [follow] one another so. The farther apart, the less they count (Parzen's window). */
    private fun strength(follow: DoubleArray, pace: Double): Double = follow[0] + 2 * (1..LAGS).sumOf { lag ->
        val far = lag / (LAGS + 1.0)
        val weight = if (far <= 0.5) 1 - 6 * far * far * (1 - far) else 2 * (1 - far) * (1 - far) * (1 - far)
        weight * follow[lag] * cos(2 * PI * pace * lag)
    }
}
