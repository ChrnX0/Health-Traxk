package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/**
 * How far along its route a workout was at each moment. Its kilometres and its best times are both read from here, so that they never disagree, and
 * the whole of it is as long as the distance that the app tells of the workout, when the two are near enough to speak of the same way.
 */
public class RouteWay private constructor(
    private val marks: List<Mark>,
    /** Whether the route goes with the workout's distance well enough to say in how long a part of it was gone. */
    public val sure: Boolean,
    /** How long the workout was: [shown] metres in [lasted] seconds, stops and all. */
    private val shown: Int,
    private val lasted: Double,
) {
    /** [metres] of the way, gone between two moments in Unix seconds. It begins [start] metres after the route does. */
    public data class Stretch(val from: Double, val to: Double, val start: Double, val metres: Double) {
        public val seconds: Int get() = (to - from).roundToInt()
    }

    /** [metres] gone by [time]. */
    private class Mark(val time: Double, val metres: Double, val height: Double?)

    public val metres: Double get() = marks.last().metres

    /** The moments, in Unix seconds, at which it begins and ends. */
    public val from: Double get() = marks.first().time
    public val to: Double get() = marks.last().time

    /** The metres gone by [time]. */
    public fun gone(time: Double): Double {
        val i = marks.binarySearch { if (it.time <= time) -1 else 1 }.inv()
        if (i == 0) return 0.0
        if (i > marks.lastIndex) return metres
        val (a, b) = marks[i - 1] to marks[i]
        return a.metres + (time - a.time) / (b.time - a.time) * (b.metres - a.metres)
    }

    /** Whether the place was known all along between two moments, with no more than [HOLE_S] seconds from one step to the next. */
    public fun seen(from: Double, to: Double): Boolean =
        from >= this.from && to <= this.to && (1..marks.lastIndex).none { i ->
            marks[i].time > from && marks[i - 1].time < to && marks[i].time - marks[i - 1].time > HOLE_S
        }

    /** Each whole kilometre, and what was left after the last one when it is worth telling. Empty under one kilometre. */
    public fun kilometres(): List<Stretch> {
        val whole = ((metres + NEAR) / KM).toInt()
        if (whole == 0) return emptyList()
        val out = (0 until whole).map { Stretch(arriving(it * KM), arriving((it + 1) * KM), it * KM, KM) }
        val rest = metres - whole * KM
        return if (rest >= SHORTEST) out + Stretch(out.last().to, marks.last().time, whole * KM, rest) else out
    }

    /**
     * The least time in which [metres] were gone, wherever along the way that was. A stop in the middle counts. Null when the way is shorter, or when
     * the workout as a whole was faster than that: then it was gone where the route isn't known.
     */
    public fun fastest(metres: Double): Stretch? {
        if (this.metres < metres - NEAR) return null
        var best: Stretch? = null
        fun consider(from: Double, to: Double, start: Double) {
            if (best.let { it == null || to - from < it.to - it.from - SAME }) best = Stretch(from, to, start, metres)
        }
        // From one mark to the next the pace is even, so the fastest stretch begins on a mark or ends on one.
        for (m in marks) {
            if (m.metres + metres > this.metres + NEAR) break
            consider(leaving(m.metres), arriving(m.metres + metres), m.metres)
        }
        for (m in marks) if (m.metres >= metres) consider(leaving(m.metres - metres), arriving(m.metres), m.metres - metres)
        // Of so many such stretches in the workout, the fastest took no longer than all of them do on average.
        val times = (shown / metres).toInt()
        return best?.takeIf { (it.to - it.from) * LONGER * times <= lasted }
    }

    /** How many metres lower a [stretch] ended than it began; null when either height is unknown. */
    public fun drop(stretch: Stretch): Int? {
        // One height alone may be many metres off.
        fun around(time: Double) = marks.filter { it.time >= time - AROUND_S && it.time <= time + AROUND_S }.mapNotNull { it.height }.takeIf { it.isNotEmpty() }?.average()
        val from = around(stretch.from) ?: return null
        val to = around(stretch.to) ?: return null
        return (from - to).roundToInt()
    }

    /** The first moment at which [goal] metres had been gone. */
    private fun arriving(goal: Double): Double {
        val i = marks.binarySearch { if (it.metres < goal - NEAR) -1 else 1 }.inv()
        if (i > marks.lastIndex) return marks.last().time
        return if (i == 0) marks[0].time else between(marks[i - 1], marks[i], goal)
    }

    /** The last moment at which only [goal] metres had been gone. */
    private fun leaving(goal: Double): Double {
        val i = marks.binarySearch { if (it.metres <= goal + NEAR) -1 else 1 }.inv() - 1
        if (i < 0) return marks[0].time
        return if (i == marks.lastIndex) marks[i].time else between(marks[i], marks[i + 1], goal)
    }

    private fun between(a: Mark, b: Mark, goal: Double) = a.time + ((goal - a.metres) / (b.metres - a.metres)).coerceIn(0.0, 1.0) * (b.time - a.time)

    public companion object {
        /**
         * The way of a [route] in a workout from [from] to [to], in Unix seconds, of which the app tells [shown] metres. Null with less than two places.
         * Its steps are those of [RouteMeter], which the distance of a workout recorded by the phone is made of.
         */
        public fun of(route: List<PhoneFix>, shown: Int?, from: Long, to: Long, onFoot: Boolean): RouteWay? {
            val fastest = if (onFoot) RouteMeter.FASTEST_ON_FOOT else RouteMeter.FASTEST
            val meter = RouteMeter(fastest)
            val steps = route.mapNotNull { fix -> if (meter.add(fix)) Mark(fix.time.toDouble(), meter.metres, fix.altitudeM) else null }
            if (steps.size < 2) return null
            val each = steps.zipWithNext { a, b -> b.metres - a.metres to b.time - a.time }
            val seen = each.filter { (_, seconds) -> seconds <= HOLE_S }
            val usual = if (seen.isEmpty()) null else seen.sumOf { it.first } / seen.sumOf { it.second }
            // Where there were no fixes, a wrong one after them would make a sprint: it was gone no faster than the rest.
            val gone = each.map { (metres, seconds) -> if (usual == null || seconds <= HOLE_S) metres else minOf(metres, usual * seconds) }
            val length = gone.sum()
            val ratio = if (shown != null && length > 0) shown / length else 0.0
            // The meter begins anew where a place far off turned out to be right: nobody knows what was gone until there.
            val whole = route.first().time - from <= END_S && to - route.last().time <= END_S && each.indices.all { gone[it] > 0 && gone[it] == each[it].first }
            // What the route lacks was gone while the place wasn't known, and there is a limit to how fast.
            val unseen = maxOf(route.first().time - from, 0) + maxOf(to - route.last().time, 0) + each.filter { (_, seconds) -> seconds > HOLE_S }.sumOf { it.second }
            val fits = (shown ?: 0) * LONGER - length <= unseen * fastest
            val scale = when {
                ratio < LONGER -> 1.0
                ratio <= A_LITTLE_SHORTER -> ratio
                // Shorter than the workout was: corners cut, or a part missing, and that part isn't to be spread over the others.
                ratio <= SHORTER && whole -> ratio
                else -> 1.0
            }
            var total = 0.0
            val marks = mutableListOf(Mark(steps[0].time, 0.0, steps[0].height))
            gone.forEachIndexed { i, metres ->
                val next = steps[i + 1]
                // Much slower than the rest is a stop. It ended just in time to be where the next step was.
                if (usual != null && metres < usual * each[i].second * STOPPED) marks += Mark(next.time - metres / usual, total, null)
                total += metres * scale
                marks += Mark(next.time, total, next.height)
            }
            return RouteWay(marks, sure = ratio >= LONGER && fits, shown ?: 0, lasted = maxOf((to - from).toDouble(), marks.last().time - marks.first().time))
        }

        private const val KM = 1_000.0

        /** What is left after the last whole kilometre is told from this many metres on. */
        private const val SHORTEST = 50.0

        /** Metres that make no difference, so that 5 000 m added up from thousands of pieces are 5 km. */
        private const val NEAR = 0.01

        /** Seconds that make no difference: of two stretches as fast, the first. */
        private const val SAME = 1e-6

        /** Heights are averaged this many seconds to each side. */
        private const val AROUND_S = 15.0

        /** Seconds with no step from which a part of the way is a guess. */
        private const val HOLE_S = 30L

        /** The share of the usual pace under which nobody goes on: it stood for a while. */
        private const val STOPPED = 0.25

        /** A route with all of the workout begins and ends this near to it. */
        private const val END_S = 30L

        /**
         * The least and the most that the workout's distance may be of the route's for the route to be drawn to it. Sport watches are off by 3 to 6% on
         * average. A route that is [A_LITTLE_SHORTER] lacks no more than the metres after its last step.
         */
        private const val LONGER = 0.9
        private const val A_LITTLE_SHORTER = 1.01
        private const val SHORTER = 1.03
    }
}
