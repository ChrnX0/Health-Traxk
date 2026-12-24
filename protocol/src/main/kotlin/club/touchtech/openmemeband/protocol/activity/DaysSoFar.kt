package club.touchtech.openmemeband.protocol.activity

/** The days a period is held to: the 7 in "5 of 7 days". */
public object DaysSoFar {
    /**
     * Which of the days so far count, by index. [has] says of each whether it has what is asked of it: a reading, its goal
     * met. [open] is the index of today: with hours still to come it isn't missing, so it only counts once it has it,
     * unless it is all there is.
     */
    public fun which(has: List<Boolean>, open: Int?): List<Int> = has.indices.filter { it != open || has[it] }.ifEmpty { has.indices.toList() }

    /** How many those are. */
    public fun of(has: List<Boolean>, open: Int?): Int = which(has, open).size

    /** On [met] days [of] those that count. */
    public data class Tally(public val met: Int, public val of: Int)

    /** On how many days a value reached [goal]. A day without one says nothing about the goal. */
    public fun reached(values: List<Int?>, goal: Int, open: Int?): Tally {
        val read = values.indices.filter { values[it] != null }
        val met = read.map { (values[it] ?: 0) >= goal }
        return Tally(met.count { it }, of(met, read.indexOf(open)))
    }
}
