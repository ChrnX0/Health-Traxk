package club.touchtech.openmemeband.protocol.activity

/** A bar of the chart of a night's movement: its seconds of movement from [start] to [end]. [moving] is null when that time wasn't recorded. */
public data class MotionBar(val start: Long, val end: Long, val moving: Int?)

/** Five minutes of the clock. */
private const val BAR_S = 300L

/**
 * The night from [start] to [end] in bars of five minutes. Those without a movement that follow one another are one long bar, and so
 * are those without a record.
 */
public fun motionBars(stretches: List<MotionStretch>, start: Long, end: Long): List<MotionBar> = buildList {
    var from = start
    while (from < end) {
        val to = minOf(end, (from / BAR_S + 1) * BAR_S)
        val inside = stretches.between(from, to)
        val seen = inside.filter { it.moving }.sumOf { it.seconds }
        // A few still seconds don't say that the rest of the bar was still.
        val moving = seen.takeIf { it > 0 || inside.sumOf { s -> s.seconds } * 2 >= to - from }
        val last = lastOrNull()
        if (last != null && last.moving == moving && (moving ?: 0) == 0) set(lastIndex, last.copy(end = to)) else add(MotionBar(from, to, moving))
        from = to
    }
}
