package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.PhoneFix
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom

/**
 * A walk that nobody walked, as a phone would have told of it, to see how far from the truth the account of its metres may be. The error of a place wanders
 * slowly and shakes a little, as that of a real phone does; that of the speed is another one, for the satellites tell it by another way. The phone's own
 * filter comes a second behind, and so rounds off a sharp turn.
 */
internal class MadeWalk(seed: Int, way: Way, signal: Signal, stops: Int = 0, hole: Boolean = false) {
    enum class Way {
        STRAIGHT,

        /** Once round and round a track of 400 m. */
        TRACK,

        /** Round a block of 90 by 60 m, with sharp corners. */
        BLOCK,

        /** There and back between two marks 100 m from each other. */
        BACK_AND_FORTH,
    }

    /** How far off a place is, how fast that changes in seconds, how much it shakes, and how far off the speed is each way. */
    enum class Signal(val metres: Double, val seconds: Double, val shake: Double, val speed: Double) {
        OPEN_SKY(1.5, 120.0, 0.2, 0.12),
        AMONG_HOUSES(3.5, 60.0, 0.5, 0.2),
        UNDER_TREES(6.0, 30.0, 1.0, 0.35),
    }

    private val random = Random(seed)
    private val normal = random.asJavaRandom()

    /** What the phone told, from eight seconds before the start on. The start is at [START]. */
    val fixes: List<WalkFix>

    /** What was walked in the six minutes. */
    val metres: Double

    /** From when to when somebody stood, in seconds from the start. */
    val halts: List<Pair<Double, Double>> = List(stops) { i ->
        // Each in its own part of the walk, so that no two of them are one.
        val part = 280.0 / stops
        (40 + part * i + random.nextDouble(0.0, part - 45)).let { it to it + random.nextDouble(8.0, 35.0) }
    }

    init {
        val base = random.nextDouble(1.1, 2.0)
        val east = Wandering(signal.metres, signal.seconds)
        val north = Wandering(signal.metres, signal.seconds)
        val whim = Wandering(0.06, 20.0)
        val gone = random.nextDouble(40.0, 300.0).let { it..it + random.nextDouble(8.0, 28.0) }
        val phase = random.nextDouble()
        val told = mutableListOf<WalkFix>()
        var walked = 0.0
        var speed = 0.0
        var at = place(way, 0.0)
        var seen = at
        var pushed = 0.0 to 0.0
        var whole = 0.0
        for (step in 1..3_740) {
            val t = -8 + step * TICK
            val wanted = if (t < 0.4 || halts.any { t >= it.first && t < it.second }) 0.0 else base * (1 + whim.next())
            speed += (wanted - speed) * TICK / 0.5
            walked += speed * TICK
            if (step == 3_680) whole = walked
            val now = place(way, walked)
            pushed = pushed.first + ((now.first - at.first) / TICK - pushed.first) * TICK to pushed.second + ((now.second - at.second) / TICK - pushed.second) * TICK
            at = now
            seen = seen.first + pushed.first * TICK + (now.first - seen.first) * TICK / 2 to seen.second + pushed.second * TICK + (now.second - seen.second) * TICK / 2
            val x = seen.first + east.next()
            val y = seen.second + north.next()
            if (step % 10 != 0 || (hole && t in gone)) continue
            val pace = hypot(pushed.first + signal.speed * normal.nextGaussian(), pushed.second + signal.speed * normal.nextGaussian())
            told += fix(
                START + ((t + phase) * 1000).toLong(), x + signal.shake * normal.nextGaussian(), y + signal.shake * normal.nextGaussian(),
                speed = pace, accuracyM = signal.metres * random.nextDouble(1.0, 1.8),
            )
        }
        // The moments that are told are those of the phone's own second, up to one later than the walk's.
        fixes = told.map { it.copy(ms = it.ms - (phase * 1000).toLong()) }
        metres = whole
    }

    private inner class Wandering(private val size: Double, seconds: Double) {
        private val keep = exp(-TICK / seconds)
        private var now = size * normal.nextGaussian()

        fun next(): Double {
            now = keep * now + size * sqrt(1 - keep * keep) * normal.nextGaussian()
            return now
        }
    }

    companion object {
        /** Milliseconds of the phone's clock. */
        const val START = 5_000_000L
        private const val TICK = 0.1

        /** [east] and [north] in metres from a corner of São Paulo. */
        fun fix(ms: Long, east: Double, north: Double = 0.0, speed: Double? = null, accuracyM: Double? = 4.0, altitudeM: Double? = null, unsureM: Double = 3.0) = WalkFix(
            ms,
            PhoneFix(
                time = ms / 1000,
                lat = -23.55 + north / 111_195,
                lon = -46.63 + east / 101_930,
                altitudeM = altitudeM,
                speedMs = speed?.toFloat(),
                accuracyM = accuracyM?.toFloat(),
                verticalAccuracyM = altitudeM?.let { unsureM.toFloat() },
            ),
        )

        /** Where somebody is after so many metres of the [way]. */
        private fun place(way: Way, metres: Double): Pair<Double, Double> = when (way) {
            Way.STRAIGHT -> metres to 0.0
            Way.TRACK -> oval(metres, 84.39, 36.8)
            Way.BACK_AND_FORTH -> oval(metres, 100.0, 0.6)
            Way.BLOCK -> {
                val s = metres % 300
                when {
                    s < 90 -> s to 0.0
                    s < 150 -> 90.0 to s - 90
                    s < 240 -> 240 - s to 60.0
                    else -> 0.0 to 300 - s
                }
            }
        }

        /** Two straights with a half circle at each end. */
        private fun oval(metres: Double, straight: Double, radius: Double): Pair<Double, Double> {
            val bend = PI * radius
            val s = metres % (2 * (straight + bend))
            return when {
                s < straight -> s to 0.0
                s < straight + bend -> ((s - straight) / radius).let { straight + radius * sin(it) to radius - radius * cos(it) }
                s < 2 * straight + bend -> 2 * straight + bend - s to 2 * radius
                else -> ((s - 2 * straight - bend) / radius).let { -radius * sin(it) to radius + radius * cos(it) }
            }
        }
    }
}
