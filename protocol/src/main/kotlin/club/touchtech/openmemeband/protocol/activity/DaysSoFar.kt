package club.touchtech.openmemeband.protocol.activity

/** The days a period is held to: the 7 in "5 of 7 days". */
public object DaysSoFar {
    /**
     * How many of the days so far count. [has] says of each whether it has what is asked of it: a reading, a night, its
     * goal met. [open] is the index of today: with hours still to come it isn't missing, so it only counts once it has
     * it, unless it is all there is.
     */
    public fun of(has: List<Boolean>, open: Int?): Int = has.indices.count { it != open || has[it] }.takeIf { it > 0 } ?: has.size
}
