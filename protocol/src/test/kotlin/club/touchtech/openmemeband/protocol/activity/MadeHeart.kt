package club.touchtech.openmemeband.protocol.activity

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A sleeper's heart made up for a test, over [seconds], and what a band on the wrist writes of it. Its beats come about a second apart. The breath, [breath]
 * cycles to a beat and never quite even, sways the time between them by so many ms at each second, [sway], and each beat has a part of its own besides.
 */
internal class MadeHeart(seconds: Int, breath: Double = 0.25, seed: Long = 1, sway: (Double) -> Double) {
    constructor(seconds: Int, sway: Double, breath: Double = 0.25, seed: Long = 1) : this(seconds, breath, seed, { sway })

    /** When each beat came, in seconds from the start. */
    private val at = arrayListOf(0.0)

    /** The RMSSD of all of them in ms, as an ECG would give it. */
    val rmssd: Double

    init {
        val dice = Dice(seed)
        var t = 0.0
        var phase = 0.0
        while (t < seconds) {
            t += (1000 + 40 * sin(2 * PI * t / 900) + sway(t) * (sin(phase) + 0.4 * dice.normal())) / 1000
            phase += 2 * PI * breath * (1 + 0.1 * sin(2 * PI * t / 600))
            at += t
        }
        rmssd = sqrt(at.windowed(3) { (a, b, c) -> (1000 * (c - 2 * b + a)).let { it * it } }.average())
    }

    /**
     * What the band writes of it from [start] on (Unix s): it has each beat some [light] ms early or late, sees them [step] ms apart and misses a share of
     * them, [lost].
     */
    fun onTheBand(start: Long, light: Double = 8.0, step: Int = 40, lost: Double = 0.0, seed: Long = 7): RrIntervals {
        val dice = Dice(seed)
        val seen = at.mapNotNull { t ->
            val off = light * dice.normal()
            val gone = dice.share() < lost
            if (gone) null else floor((t * 1000 + off) / step + 0.5).toInt() * step
        }
        return beatsFrom(start, seen.zipWithNext { a, b -> b - a })
    }
}

/** Beats that follow one another from [start] on (Unix s), [intervals] ms apart. */
internal fun beatsFrom(start: Long, intervals: List<Int>): RrIntervals {
    var t = start * 1000
    return RrIntervals(LongArray(intervals.size) { i -> t += intervals[i]; t }, intervals.toIntArray())
}
