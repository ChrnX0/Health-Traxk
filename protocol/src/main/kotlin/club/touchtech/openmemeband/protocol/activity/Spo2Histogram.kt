package club.touchtech.openmemeband.protocol.activity

/**
 * Distribution histogram of overnight SpO₂ samples and estimated coverage of the sleep window.
 * Idea 030: SpO₂ histogram.
 */
public data class Spo2Histogram(
    public val sampleCount: Int,
    public val min: Int,
    public val median: Int,
    public val below90: Int,
    public val band90to94: Int,
    public val band95to97: Int,
    public val band98to100: Int,
    public val coveragePercent: Int,
) {
    public companion object {
        public fun compute(
            series: SleepReadingSeries?,
            sessionStart: Long,
            sessionEnd: Long,
        ): Spo2Histogram? {
            if (series == null) return null
            val values = series.samples
                .asSequence()
                .map { it.value }
                .filter { it in 50..100 }
                .sorted()
                .toList()
            if (values.isEmpty()) return null

            val mid = values.size / 2
            val median = if (values.size % 2 == 1) {
                values[mid]
            } else {
                (values[mid - 1] + values[mid]) / 2
            }

            var below90 = 0
            var band90to94 = 0
            var band95to97 = 0
            var band98to100 = 0
            for (v in values) {
                when {
                    v < 90 -> below90++
                    v <= 94 -> band90to94++
                    v <= 97 -> band95to97++
                    else -> band98to100++
                }
            }

            val durationSeconds = (sessionEnd - sessionStart).coerceAtLeast(1L)
            val interval = series.intervalSeconds.coerceAtLeast(1).toLong()
            val coverage = ((values.size.toLong() * interval) * 100L / durationSeconds).toInt().coerceIn(0, 100)

            return Spo2Histogram(
                sampleCount = values.size,
                min = values.first(),
                median = median,
                below90 = below90,
                band90to94 = band90to94,
                band95to97 = band95to97,
                band98to100 = band98to100,
                coveragePercent = coverage,
            )
        }
    }
}
