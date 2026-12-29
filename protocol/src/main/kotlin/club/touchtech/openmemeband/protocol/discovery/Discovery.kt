package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/** One night's value of one signal. [day] is the day it was woken up on, as days since 1970; one reading per day. */
public data class Reading(
    val day: Long,
    val value: Double,
    /** Who measured it (the band, an import). Numbers from different sources are never one baseline. */
    val source: String? = null,
)

/** A number, the margin it holds at about 95%, and how many nights it came from. */
public data class Estimate(val value: Double, val low: Double, val high: Double, val nights: Int)

/**
 * The smallest difference worth a word: this [amount] in the number's own unit or, [ofItself], this much of what it is held against, for a number that some
 * people have several times as much of as others.
 */
public data class Noticeable(val amount: Double, val ofItself: Boolean = false) {
    /** In the number's own unit, for a difference from [value]. */
    public fun from(value: Double): Double = if (ofItself) amount * abs(value) else amount
}

/**
 * What a night is measured by. [step] is the smallest spread believed, on the scale the signal is compared on,
 * so that a run of identical nights doesn't turn one step of the sensor into an event. [noticeable] is the
 * smallest difference worth acting on. Both are choices of this app, not findings.
 */
public enum class NightMetric(internal val step: Double, public val noticeable: Noticeable, internal val strain: Int) {
    /** Beats per minute. */
    RESTING_HR(1.0, Noticeable(2.0), 1),

    /**
     * RMSSD in ms, compared on the log scale: it is lopsided between nights, and that is the usual choice for a personal range (Plews et al. 2013, Sports Med 43:773).
     * One person has 20 ms and another 100, so what is worth a word is a tenth of one's own. How that was chosen: docs/motor-de-descobertas.md.
     */
    HRV(0.05, Noticeable(0.1, ofItself = true), -1),

    /** Percent. */
    SPO2(1.0, Noticeable(1.0), -1),

    /** Breaths per minute. */
    BREATHING(0.3, Noticeable(0.5), 1),

    /** Minutes asleep. It says nothing about strain: a short night is often a choice. */
    SLEEP_MINUTES(10.0, Noticeable(15.0), 0),
    ;

    internal fun scaled(value: Double): Double = if (this == HRV) ln(value) else value
    internal fun unscaled(value: Double): Double = if (this == HRV) exp(value) else value
}

internal fun List<Reading>.usable(): List<Reading> = filter { it.value.isFinite() && it.value > 0 }

/** The value [share] of the way through [sorted], between neighbours when it falls between them. */
internal fun quantile(sorted: DoubleArray, share: Double): Double {
    val position = share * (sorted.size - 1)
    val low = position.toInt()
    val high = minOf(low + 1, sorted.size - 1)
    return sorted[low] + (position - low) * (sorted[high] - sorted[low])
}

/** The mean without the lowest and highest fifth: close to the median, but it doesn't jump in whole beats. */
internal fun trimmedMean(values: DoubleArray): Double {
    val sorted = values.sortedArray()
    val cut = sorted.size / 5
    var sum = 0.0
    for (i in cut until sorted.size - cut) sum += sorted[i]
    return sum / (sorted.size - 2 * cut)
}

/** Draws nights again, with repeats, in runs of [block]: a night resembles the one before, and runs keep that. */
internal fun redraw(values: DoubleArray, block: Int, random: Random): DoubleArray {
    val out = DoubleArray(values.size)
    var i = 0
    while (i < out.size) {
        val start = random.nextInt(values.size)
        for (j in 0 until minOf(block, out.size - i)) out[i + j] = values[(start + j) % values.size]
        i += block
    }
    return out
}

/** The nights in another order, moved in whole runs of [block] so that each keeps its neighbours. */
internal fun reorder(values: DoubleArray, block: Int, random: Random): DoubleArray {
    val turn = random.nextInt(values.size)
    val starts = (values.indices step block).shuffled(random)
    val out = DoubleArray(values.size)
    var i = 0
    for (start in starts) for (j in start until minOf(start + block, values.size)) out[i++] = values[(j + turn) % values.size]
    return out
}

/** Wilson's interval for [hits] of [of], in percent; it stays sensible with few nights and at 0 or 100%. */
internal fun share(hits: Int, of: Int): Estimate {
    val z = 1.96
    val p = hits.toDouble() / of
    val scale = 1 + z * z / of
    val middle = (p + z * z / (2 * of)) / scale
    val half = z * sqrt(p * (1 - p) / of + z * z / (4.0 * of * of)) / scale
    return Estimate(100 * p, 100 * minOf(p, middle - half), 100 * maxOf(p, middle + half), of)
}
