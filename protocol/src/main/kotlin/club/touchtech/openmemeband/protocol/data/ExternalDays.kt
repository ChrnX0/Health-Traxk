package club.touchtech.openmemeband.protocol.data

/**
 * Turns what other apps recorded into one number a day, from a single app wherever a day adds up: two apps that
 * counted the same walk must never be added up.
 */
public object ExternalDays {
    /** How several readings of one day become the day's number. */
    public enum class Rule { LATEST, AVERAGE, TOTAL }

    /** [day] is an epoch day, [time] Unix seconds. [second] is the other half of a pair, such as the lower blood pressure. */
    public data class Reading(public val day: Long, public val time: Long, public val value: Double, public val second: Double?, public val app: String)

    /** One bar or dot of the chart, for the days [from]..[to]. */
    public data class Point(public val from: Long, public val to: Long, public val value: Double, public val second: Double?)

    /** The apps in [readings], the one with the most days first and, among equals, the one that recorded last. */
    public fun apps(readings: List<Reading>): List<String> = readings.groupBy { it.app }.entries
        .sortedWith(compareByDescending<Map.Entry<String, List<Reading>>> { e -> e.value.distinctBy { it.day }.size }.thenByDescending { e -> e.value.maxOf { it.time } })
        .map { it.key }

    /**
     * [readings] as points of [step] days, the last one ending on [until]. Null where nothing was
     * recorded: a gap isn't zero. A point of several days is the average of the days that have a number, without [open],
     * a day still adding up, unless it is all there is.
     */
    public fun points(readings: List<Reading>, until: Long, count: Int, step: Int, rule: Rule, open: Long? = null): List<Point?> {
        val days = readings.groupBy { it.day }.mapValues { (_, r) -> ofDay(r, rule) }
        return List(count) { i ->
            val to = until - (count - 1 - i).toLong() * step
            val from = to - step + 1
            val there = (from..to).filter { it in days }
            val known = there.filter { it != open }.ifEmpty { there }.map(days::getValue)
            if (known.isEmpty()) null else Point(from, to, known.map { it.first }.average(), known.mapNotNull { it.second }.takeIf { it.isNotEmpty() }?.average())
        }
    }

    private fun ofDay(readings: List<Reading>, rule: Rule): Pair<Double, Double?> {
        val seconds = readings.mapNotNull { it.second }
        return when (rule) {
            Rule.LATEST -> readings.maxBy { it.time }.let { it.value to it.second }
            Rule.AVERAGE -> readings.map { it.value }.average() to seconds.takeIf { it.isNotEmpty() }?.average()
            Rule.TOTAL -> readings.sumOf { it.value } to seconds.takeIf { it.isNotEmpty() }?.sum()
        }
    }
}
