package club.touchtech.openmemeband.protocol.activity

/** Selects the recent export interval. Epoch seconds in UTC. */
public object HealthExportWindow {
    private const val DAY_SECONDS = 86_400L
    private const val HOUR_SECONDS = 3_600L
    private const val MAX_WINDOW_SECONDS = 14 * DAY_SECONDS

    public fun from(
        now: Long,
        lastSuccess: Long,
        allowedWrites: Set<String>,
        previousWrites: Set<String>,
        includeRecentHistory: Boolean = false,
    ): Long = when {
        includeRecentHistory || lastSuccess <= 0L || lastSuccess > now ||
            allowedWrites.any { it !in previousWrites } -> now - 30 * DAY_SECONDS
        else -> lastSuccess - DAY_SECONDS
    }

    /**
     * UTC ranges for recent data and files that arrived late. Band files are often dated at
     * local midnight, and overnight sessions can cross the date on the file.
     * Hour-aligned boundaries keep the Health Connect buckets intact.
     */
    public fun ranges(recentFrom: Long, now: Long, pendingFileTimes: List<Long>): List<LongRange> {
        val endExclusive = now - Math.floorMod(now, HOUR_SECONDS) + HOUR_SECONDS
        val recentStart = recentFrom - Math.floorMod(recentFrom, HOUR_SECONDS)
        val days = pendingFileTimes.asSequence()
            .filter { it in 1 until endExclusive }
            .map { it / DAY_SECONDS * DAY_SECONDS }
            .toSortedSet()
        val intervals = days.map { day ->
            (day - DAY_SECONDS).coerceAtLeast(0) until minOf(endExclusive, day + 2 * DAY_SECONDS)
        }
        val merged = mutableListOf<LongRange>()
        for (range in (intervals + listOf(recentStart until endExclusive)).sortedBy { it.first }) {
            if (range.isEmpty()) continue
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) {
                merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
            } else {
                merged += range
            }
        }
        return buildList {
            for (range in merged) {
                var start = range.first
                while (start <= range.last) {
                    val end = minOf(start + MAX_WINDOW_SECONDS, range.last + 1)
                    add(start until end)
                    start = end
                }
            }
        }
    }
}
