package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * How far the heart rate of a long run rose above what its pace asked for: from the [first] half to the [second], once the first ten minutes were over.
 * [beats] is what the second had above its own pace, by the line that [HeartAtPace] goes along.
 */
public data class HeartDrift(val first: Half, val second: Half, val beats: Int) {
    /** From when to when in Unix seconds, and the pace (seconds a kilometre) and heart rate of the minutes that count. */
    public data class Half(val from: Long, val to: Long, val paceS: Int, val bpm: Int)

    public enum class Kind { RISES, KEEPS, FALLS }

    /** In 82,303 marathon runners the heart rate was said to come apart from the pace at 2.5% (Smyth et al. 2022, https://doi.org/10.1007/s40279-022-01680-5). */
    public val kind: Kind get() = when {
        beats >= first.bpm * APART -> Kind.RISES
        beats <= -first.bpm * APART -> Kind.FALLS
        else -> Kind.KEEPS
    }

    /** One minute of the way: the metres gone in it and in the one before. No [bpm] where too little was read, or where nobody knows the way that was gone. */
    private class Minute(val metres: Double, val before: Double, val bpm: Int?)

    public companion object {
        /**
         * From the [readings] of the heart rate, each of which stands for [holdSeconds] at most, over a [way] of 40 minutes or more. Null when the two
         * halves can't be told apart from something else: a run at uneven paces, a climb in only one of them, too few readings.
         */
        public fun of(way: RouteWay, readings: List<Pair<Long, Int>>, holdSeconds: Int, resting: Int?): HeartDrift? {
            if (!way.sure || resting == null || way.to - way.from < LEAST_S) return null
            val standing = HeartAtPace.standing(resting)
            val begin = way.from + WARM_UP_S
            val spans = ((begin + way.to) / 2).let { listOf(begin to it, it to way.to) }
            val minutes = spans.map { (from, to) ->
                List(((to - from) / 60).toInt()) { i ->
                    val at = from + i * 60
                    val bpm = if (way.seen(at, at + 60)) SplitReadings.average(readings, at, at + 60, holdSeconds)?.value else null
                    Minute(way.gone(at + 60) - way.gone(at), way.gone(at) - way.gone(at - 60), bpm)
                }
            }
            val usual = DayRibbon.median(minutes.flatten().map { it.metres }).takeIf { it > 0 } ?: return null
            // In a stop the heart rate comes down, and it takes a while to be up again.
            val run = minutes.map { half -> half.filter { it.bpm != null && minOf(it.metres, it.before) >= usual * GOING } }
            if (run.indices.any { run[it].size < maxOf(MIN_MINUTES, (minutes[it].size + 1) / 2) }) return null
            val speeds = run.map { half -> half.map { it.metres }.average() }
            fun near(metres: Double, speed: Double) = abs(metres - speed) <= speed * EVEN
            if (!near(speeds[1], speeds[0]) || run.indices.any { i -> run[i].count { near(it.metres, speeds[i]) } < run[i].size * MOSTLY }) return null
            val grades = spans.map { (from, to) -> grade(way, from, to) }
            if (grades.none { it == null } && abs(grades[0]!! - grades[1]!!) > SAME_GRADE) return null
            val (first, second) = spans.mapIndexed { i, (from, to) ->
                Half(from.roundToLong(), to.roundToLong(), (60_000 / speeds[i]).roundToInt(), run[i].mapNotNull { it.bpm }.average().roundToInt())
            }
            if (first.bpm <= standing) return null
            return HeartDrift(first, second, (second.bpm - HeartAtPace.carried(first.bpm, standing, first.paceS, second.paceS)).roundToInt())
        }

        /** Metres down for each one gone; null when the heights aren't known. */
        private fun grade(way: RouteWay, from: Double, to: Double): Double? {
            val metres = way.gone(to) - way.gone(from)
            return way.drop(RouteWay.Stretch(from, to, way.gone(from), metres))?.let { it / metres }
        }

        private const val APART = 0.025

        /** The heart rate drifts from the first 10 to 20 minutes on (Coyle and González-Alonso 2001, https://doi.org/10.1097/00003677-200104000-00009). */
        private const val WARM_UP_S = 600

        // The rest are choices of this app.
        private const val LEAST_S = 2_400
        private const val MIN_MINUTES = 10

        /** Under this share of the usual pace one stands or walks. */
        private const val GOING = 0.75

        /** A run is even when this share of its minutes is this near to the pace of its half, and so is the pace of one half to that of the other. */
        private const val MOSTLY = 0.8
        private const val EVEN = 0.15

        /** Half a metre up in a hundred asks for some 2% more. */
        private const val SAME_GRADE = 0.005
    }
}
