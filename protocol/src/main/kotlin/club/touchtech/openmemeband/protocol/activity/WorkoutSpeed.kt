package club.touchtech.openmemeband.protocol.activity

/** Speed for sports whose file has the metres of each second but no speed, such as a run. */
public object WorkoutSpeed {
    /** Seconds on each side of a moment that its speed is worked out from: one second alone moves in steps of 10 cm and jumps. */
    private const val HALF_WINDOW = 5

    /**
     * [details] with the missing speeds filled in from the distance, in m/s. A segment where the band sent any speed
     * stays as it is. Segments are kept apart, since the time between them is a pause.
     */
    public fun fill(details: WorkoutDetails): WorkoutDetails = WorkoutDetails(
        details.segments.map { segment ->
            if (segment.size < 2 || segment.any { it.speed != null } || segment.any { it.distanceM == null }) return@map segment
            segment.mapIndexed { i, sample ->
                val from = segment[maxOf(0, i - HALF_WINDOW)]
                val to = segment[minOf(segment.lastIndex, i + HALF_WINDOW)]
                val seconds = to.time - from.time
                if (seconds <= 0) sample else sample.copy(speed = (to.distanceM!! - from.distanceM!!) / seconds)
            }
        },
    )

    /**
     * Whether the average of [speeds] (m/s) over the [seconds] in motion gives about [distanceM]. When it doesn't, the
     * unit or the file was misread and the speeds are better left out.
     */
    public fun agrees(speeds: List<Double>, seconds: Int?, distanceM: Int?): Boolean {
        if (speeds.isEmpty() || seconds == null || seconds <= 0 || distanceM == null || distanceM <= 0) return true
        return speeds.average() * seconds / distanceM in 0.8..1.2
    }
}
