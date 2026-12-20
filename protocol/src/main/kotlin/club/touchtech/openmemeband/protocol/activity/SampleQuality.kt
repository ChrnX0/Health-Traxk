package club.touchtech.openmemeband.protocol.activity

/**
 * Non-destructive sample quality assessment for a day's vital readings (roadmap item 013).
 *
 * Flags isolated readings and sparse hours without altering any measured values.
 */
public object SampleQuality {
    public enum class Level {
        GOOD,
        SPARSE,
        ISOLATED,
    }

    public data class Assessment(
        public val level: Level,
        public val totalSamples: Int,
        public val coveredHours: Int,
        public val totalHours: Int,
        public val sparseHours: Int,
        public val isolatedSamples: Int,
        public val longestGapMinutes: Int,
        public val medianIntervalMinutes: Int?,
        public val sparseHourIndices: Set<Int>,
        public val isolatedHourIndices: Set<Int>,
    )

    public fun evaluate(
        sampleSecondsInDay: List<Int>,
        daySeconds: Int = 86_400,
        isolatedGapSeconds: Int = 5_400,
        sparseHourMaxSamples: Int = 2,
    ): Assessment? {
        val sorted = sampleSecondsInDay.filter { it >= 0 }.sorted()
        if (sorted.isEmpty()) return null

        val totalHours = ((daySeconds.coerceAtLeast(3_600) + 3_599) / 3_600).coerceAtLeast(1)
        fun hourOf(sec: Int): Int = (sec / 3_600).coerceIn(0, totalHours - 1)

        val countsByHour = sorted.groupingBy(::hourOf).eachCount()
        val coveredHours = countsByHour.size
        val sparseHourIndices = countsByHour.filterValues { it <= sparseHourMaxSamples }.keys
        val sparseHours = sparseHourIndices.size

        val diffs = sorted.zipWithNext { a, b -> (b - a).coerceAtLeast(0) }
        val longestGapMinutes = (diffs.maxOrNull() ?: 0) / 60
        val medianIntervalMinutes = if (diffs.isEmpty()) {
            null
        } else {
            val sortedDiffs = diffs.sorted()
            val mid = sortedDiffs.size / 2
            val medianSec = if (sortedDiffs.size % 2 == 1) {
                sortedDiffs[mid]
            } else {
                (sortedDiffs[mid - 1] + sortedDiffs[mid]) / 2
            }
            medianSec / 60
        }

        var isolatedSamples = 0
        val isolatedHourIndices = linkedSetOf<Int>()
        if (sorted.size == 1) {
            isolatedSamples = 1
            isolatedHourIndices += hourOf(sorted[0])
        } else {
            for (i in sorted.indices) {
                val prevGap = if (i == 0) Int.MAX_VALUE else sorted[i] - sorted[i - 1]
                val nextGap = if (i == sorted.lastIndex) Int.MAX_VALUE else sorted[i + 1] - sorted[i]
                if (minOf(prevGap, nextGap) >= isolatedGapSeconds) {
                    isolatedSamples++
                    isolatedHourIndices += hourOf(sorted[i])
                }
            }
        }

        val level = when {
            sorted.size <= 3 || isolatedSamples * 2 >= sorted.size || (coveredHours <= 2 && sorted.size <= 6) -> Level.ISOLATED
            coveredHours * 3 < totalHours || sparseHours * 2 >= coveredHours || isolatedSamples > 0 || longestGapMinutes >= 240 -> Level.SPARSE
            else -> Level.GOOD
        }

        return Assessment(
            level = level,
            totalSamples = sorted.size,
            coveredHours = coveredHours,
            totalHours = totalHours,
            sparseHours = sparseHours,
            isolatedSamples = isolatedSamples,
            longestGapMinutes = longestGapMinutes,
            medianIntervalMinutes = medianIntervalMinutes,
            sparseHourIndices = sparseHourIndices,
            isolatedHourIndices = isolatedHourIndices,
        )
    }
}
