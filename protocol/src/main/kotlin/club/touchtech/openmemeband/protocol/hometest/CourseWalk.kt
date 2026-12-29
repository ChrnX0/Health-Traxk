package club.touchtech.openmemeband.protocol.hometest

import kotlin.math.ceil

/** A walk up and down a course of a known length, for where no satellite reaches. Whoever walks, or somebody with them, taps the screen at each end. */
public class CourseWalk(private val lengthM: Double, private val startMs: Long) {
    init {
        require(lengthM in LENGTHS)
    }

    private val ends = mutableListOf<Long>()

    /** The ends of the lengths that somebody rested in, by their own word. */
    private val rested = mutableSetOf<Long>()

    /** How many times the course was walked from one end to the other. */
    public val lengths: Int get() = ends.size

    /**
     * Which length, counted from one, took so much longer than the others that a tap may be missing in it. Or somebody rested there: only they know. Null
     * when there is none, or too few to tell.
     */
    public val doubtful: Int?
        get() {
            val times = (listOf(startMs) + ends).zipWithNext { a, b -> b - a }
            if (times.size < 3) return null
            val usual = times.sorted()[times.size / 2]
            return times.indices.firstOrNull { times[it] > TWICE * usual && ends[it] !in rested }?.plus(1)
        }

    /** An end was reached. Returns whether it counts: a tap that comes sooner than anybody can walk there is a finger that touched twice. */
    public fun turn(ms: Long): Boolean {
        if (ms - (ends.lastOrNull() ?: startMs) < 1000 * lengthM / SixMinuteWalk.FASTEST) return false
        ends += ms
        return true
    }

    /** The last tap was a mistake. */
    public fun takeBack() {
        ends.removeLastOrNull()
    }

    /** The [doubtful] length was two, with an end between them that nobody tapped. */
    public fun putIn() {
        val at = doubtful?.minus(1) ?: return
        ends.add(at, ((if (at == 0) startMs else ends[at - 1]) + ends[at]) / 2)
    }

    /** The [doubtful] length was one after all: somebody rested in it. */
    public fun leaveIt() {
        rested += ends[doubtful?.minus(1) ?: return]
    }

    /** By then. Of the length that wasn't walked to its end it is as much as went into the time that was left, at the pace of all the others. */
    public fun metres(toMs: Long): Double {
        val whole = ends.count { it <= toMs }
        if (whole == 0) return 0.0
        val last = ends[whole - 1]
        return lengthM * (whole + ((toMs - last) * whole.toDouble() / (last - startMs)).coerceAtMost(1.0))
    }

    /** The metres of each minute, the last one maybe not whole. */
    public fun minutes(toMs: Long): List<Double> {
        val known = listOf(startMs to 0.0) + ends.filter { it < toMs }.mapIndexed { i, ms -> ms to (i + 1) * lengthM } + (toMs to metres(toMs))
        fun at(ms: Long): Double {
            val next = known.indexOfFirst { it.first >= ms }.coerceAtLeast(1)
            val (from, gone) = known[next - 1]
            val (to, then) = known[next]
            return gone + (then - gone) * (ms - from) / (to - from)
        }
        return List(ceil((toMs - startMs) / 60_000.0).toInt()) { at(minOf(toMs, startMs + (it + 1) * 60_000L)) - at(startMs + it * 60_000L) }
    }

    public companion object {
        /** Metres. Under thirty, the many turns make the walk shorter than it could be. */
        public val LENGTHS: ClosedFloatingPointRange<Double> = 10.0..400.0
        private const val TWICE = 1.7
    }
}
