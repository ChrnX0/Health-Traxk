package club.touchtech.openmemeband.protocol.data

/**
 * Two sources of the same measure, side by side by hour. An hour only one of them covers is kept as such:
 * it is never read as zero.
 */
public object SourceComparison {
    /** One record of a counted measure (steps, distance): [value] is the total over the span. */
    public data class Counted(val span: Span, val value: Double)

    /** One reading of a measured value (heart rate). */
    public data class Reading(val time: Long, val value: Double)

    /** One hour, from [start]. Null means that source has nothing there. */
    public data class Hour(val start: Long, val first: Double?, val second: Double?)

    public data class Result(
        val hours: List<Hour>,
        val both: Int,
        val onlyFirst: Int,
        val onlySecond: Int,
        /** The two totals (counted) or means (measured) over the hours both cover; null with none. */
        val firstShared: Double?,
        val secondShared: Double?,
    ) {
        /** How much more the second source says than the first over the shared hours, in percent of the first. */
        val differencePercent: Double?
            get() {
                val a = firstShared ?: return null
                val b = secondShared ?: return null
                return if (a == 0.0) null else (b - a) * 100 / a
            }
    }

    private const val HOUR = 3600L

    /** [hourStart] is the first hour's start, so hours follow the local clock. [until] is exclusive. */
    public fun counted(first: List<Counted>, second: List<Counted>, hourStart: Long, until: Long): Result =
        result(byHour(first, hourStart, until), byHour(second, hourStart, until), hourStart, until) { it.sum() }

    public fun measured(first: List<Reading>, second: List<Reading>, hourStart: Long, until: Long): Result {
        fun means(readings: List<Reading>) = readings.filter { it.time in hourStart until until }
            .groupBy { (it.time - hourStart) / HOUR }.mapValues { (_, r) -> r.map { it.value }.average() }
        return result(means(first), means(second), hourStart, until) { it.average() }
    }

    /** A record that crosses hours is split by time between them. Time that a source told twice counts once ([RecordedOnce]). */
    private fun byHour(records: List<Counted>, from: Long, until: Long): Map<Long, Double> {
        val hours = HashMap<Long, Double>()
        // Of two records of the same time, the larger amount is kept, whichever was read first.
        val sorted = records.sortedByDescending { it.value }
        val parts = RecordedOnce.parts(sorted.map { it.span }, sorted.map { false })
        sorted.forEachIndexed { i, r ->
            parts[i].forEach { part ->
                var at = maxOf(part.start, from)
                val end = minOf(part.end, until)
                while (at < end) {
                    val hour = (at - from) / HOUR
                    val next = minOf(end, from + (hour + 1) * HOUR)
                    hours[hour] = (hours[hour] ?: 0.0) + r.value * (next - at) / r.span.seconds
                    at = next
                }
            }
        }
        return hours
    }

    private fun result(a: Map<Long, Double>, b: Map<Long, Double>, from: Long, until: Long, total: (List<Double>) -> Double): Result {
        val count = (until - from + HOUR - 1) / HOUR
        val hours = (0 until count).map { Hour(from + it * HOUR, a[it], b[it]) }
        val shared = hours.filter { it.first != null && it.second != null }
        return Result(
            hours = hours,
            both = shared.size,
            onlyFirst = hours.count { it.first != null && it.second == null },
            onlySecond = hours.count { it.first == null && it.second != null },
            firstShared = shared.mapNotNull { it.first }.takeIf { it.isNotEmpty() }?.let(total),
            secondShared = shared.mapNotNull { it.second }.takeIf { it.isNotEmpty() }?.let(total),
        )
    }
}
