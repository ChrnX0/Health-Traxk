package club.touchtech.openmemeband.protocol.activity

/** The average of a period's days for things that add up through the day, like steps and calories. */
public object DailyAverage {
    /**
     * The average of the days with a value. [open] is the index of today, still under way: half a day would
     * pull the average down, so it's left out, unless it is all there is. Null when no day has a value.
     */
    public fun of(values: List<Int?>, open: Int?): Int? {
        val finished = values.filterIndexed { i, _ -> i != open }.filterNotNull()
        return finished.ifEmpty { values.filterNotNull() }.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }
    }
}
