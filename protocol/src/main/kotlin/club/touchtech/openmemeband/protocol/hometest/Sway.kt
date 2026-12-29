package club.touchtech.openmemeband.protocol.hometest

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How much the body sways while somebody stands on one leg with the phone held against the chest, from the phone's accelerometer: the root of the mean square
 * of how far each reading is from their mean. Measured so, people whose balance is worse sway more, and it goes with what a plate under their feet measures
 * (Hsieh and others, 2019, https://doi.org/10.1016/j.gaitpost.2018.10.005, and 2021, https://doi.org/10.1016/j.gaitpost.2020.11.011). For whoever
 * always stands to the end of the time, it is the number that can still change.
 *
 * Every phone and every grip gives other numbers, so a person's own are the only ones to hold against each other.
 */
public class Sway {
    private var times = LongArray(1024)

    /** Three to a reading. */
    private var pushes = FloatArray(3 * 1024)
    private var size = 0

    /** Takes a reading of the accelerometer, in m/s² and with gravity in it, later than all before. */
    public fun add(ms: Long, x: Float, y: Float, z: Float) {
        if (size == times.size) {
            times = times.copyOf(2 * size)
            pushes = pushes.copyOf(6 * size)
        }
        times[size] = ms
        pushes[3 * size] = x
        pushes[3 * size + 1] = y
        pushes[3 * size + 2] = z
        size++
    }

    /**
     * The swaying of a try from [fromMs] to [toMs], in m/s², or null when it was too short for one or the phone told too little. The first second and the last
     * are left out, for they are the foot going up and coming down. The rest is taken in parts of about three seconds, each with its own mean: so neither
     * leaning over little by little nor a longer try makes it more.
     */
    public fun between(fromMs: Long, toMs: Long): Double? {
        val from = fromMs + EDGE_MS
        val to = toMs - EDGE_MS
        if (to - from < PART_MS) return null
        val inside = (0 until size).filter { times[it] in from..to }
        if (inside.size < LEAST_A_SECOND * (to - from) / 1000) return null
        if ((listOf(from) + inside.map { times[it] } + to).zipWithNext().any { (a, b) -> b - a > HOLE_MS }) return null
        val parts = ((to - from) / PART_MS.toDouble()).roundToInt()
        val squares = inside.groupBy { ((times[it] - from) * parts / (to - from)).coerceAtMost(parts - 1L) }.values.sumOf { part ->
            (0..2).sumOf { axis ->
                val mean = part.sumOf { pushes[3 * it + axis].toDouble() } / part.size
                part.sumOf { (pushes[3 * it + axis] - mean).let { off -> off * off } }
            }
        }
        return sqrt(squares / inside.size)
    }

    private companion object {
        const val EDGE_MS = 1_000L
        const val PART_MS = 3_000L
        const val HOLE_MS = 500L
        const val LEAST_A_SECOND = 20
    }
}
