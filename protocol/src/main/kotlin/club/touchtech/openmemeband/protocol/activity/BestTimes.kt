package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/** In how long the usual distances were gone within a workout, wherever in it that was. */
public object BestTimes {
    public enum class Distance(public val metres: Double, public val onFoot: Boolean) {
        RUN_1K(1_000.0, true),
        RUN_3K(3_000.0, true),
        RUN_5K(5_000.0, true),
        RUN_10K(10_000.0, true),
        HALF_MARATHON(21_097.5, true),
        MARATHON(42_195.0, true),
        RIDE_5K(5_000.0, false),
        RIDE_10K(10_000.0, false),
        RIDE_20K(20_000.0, false),
        RIDE_40K(40_000.0, false),
        RIDE_100K(100_000.0, false),
    }

    /**
     * The [distance] took so many [seconds], stops in the middle included, and began [start] metres into the workout. It ended [drop] metres lower;
     * null when that isn't known or too little to help.
     */
    public data class Time(val distance: Distance, val seconds: Int, val start: Int, val drop: Int?)

    /** From the shortest distance to the longest that the [way] has. None at all when it can't be right: then no part of it is to be trusted. */
    public fun of(way: RouteWay, onFoot: Boolean): List<Time> {
        if (!way.sure) return emptyList()
        val found = Distance.entries.filter { it.onFoot == onFoot }.mapNotNull { d -> way.fastest(d.metres)?.let { d to it } }
        // On foot a place far off shows best over a few hundred metres.
        val held = found.map { it.second } + listOfNotNull(if (onFoot) way.fastest(SHORT) else null)
        // The seconds are whole ones, so the last of them may not be over.
        if (held.any { it.seconds + 1 <= WorkoutRecords.quickest(it.metres, onFoot) }) return emptyList()
        return found.map { (distance, it) -> Time(distance, it.seconds, it.start.roundToInt(), down(way, it)) }
    }

    /** The records over the [times] of each workout, by when it began. Less time is better, in the whole seconds that the pages tell. */
    public fun records(times: Map<Long, List<Time>>): List<RecordProgress<Distance>> {
        val inOrder = times.entries.sortedBy { it.key }
        return Distance.entries.mapNotNull { distance ->
            RecordProgress.of(distance, inOrder.mapNotNull { (start, of) -> of.firstOrNull { it.distance == distance }?.let { RecordMark(it.seconds, start) } }) { -it }
        }
    }

    private fun down(way: RouteWay, stretch: RouteWay.Stretch) = way.drop(stretch)?.takeIf { it >= DROP && it >= stretch.metres * STEEP }

    private const val SHORT = 400.0

    /** A stretch is said to go down from this many metres on, and from this share of its length on. */
    private const val DROP = 20
    private const val STEEP = 0.01
}
