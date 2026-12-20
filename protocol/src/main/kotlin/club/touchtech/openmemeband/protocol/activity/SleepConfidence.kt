package club.touchtech.openmemeband.protocol.activity

/**
 * Evaluates how completely a sleep session is supported by stage intervals and overnight vitals.
 * Gaps are intervals inside `[sessionStart, sessionEnd]` without any stage span.
 */
public data class SleepConfidence(
    val level: Level,
    val coveragePercent: Int,
    val gapCount: Int,
    val missingMinutes: Int,
    val heartRateSamples: Int,
    val spo2Samples: Int,
) {
    public enum class Level { HIGH, MEDIUM, LOW, NONE }

    public data class Span(val start: Long, val end: Long)

    public companion object {
        public fun evaluate(
            sessionStart: Long,
            sessionEnd: Long,
            stages: List<Span>,
            heartRateSamples: Int = 0,
            spo2Samples: Int = 0,
        ): SleepConfidence {
            val total = (sessionEnd - sessionStart).coerceAtLeast(0L)
            if (total == 0L || stages.isEmpty()) {
                return SleepConfidence(Level.NONE, 0, if (total > 0L) 1 else 0, (total / 60L).toInt(), heartRateSamples, spo2Samples)
            }
            val clipped = stages.asSequence()
                .mapNotNull { span ->
                    val s = span.start.coerceIn(sessionStart, sessionEnd)
                    val e = span.end.coerceIn(sessionStart, sessionEnd)
                    if (e > s) s to e else null
                }
                .sortedBy { it.first }
                .toList()
            if (clipped.isEmpty()) {
                return SleepConfidence(Level.NONE, 0, 1, (total / 60L).toInt(), heartRateSamples, spo2Samples)
            }
            var covered = 0L
            var gaps = 0
            var cursor = sessionStart
            for ((s, e) in clipped) {
                if (s > cursor) gaps++
                if (e > cursor) {
                    covered += e - maxOf(s, cursor)
                    cursor = e
                }
            }
            if (cursor < sessionEnd) gaps++
            val percent = ((covered * 100L) / total).toInt().coerceIn(0, 100)
            val missingMin = ((total - covered) / 60L).toInt().coerceAtLeast(0)
            val level = when {
                percent >= 90 -> Level.HIGH
                percent >= 65 -> Level.MEDIUM
                else -> Level.LOW
            }
            return SleepConfidence(level, percent, gaps, missingMin, heartRateSamples, spo2Samples)
        }
    }
}
