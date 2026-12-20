package club.touchtech.openmemeband.protocol.activity

/**
 * Separates awakenings, off-wrist segments, and missing-sample timeline gaps within a sleep session.
 * Idea 026: Interruptions report.
 */
public data class SleepInterruptions(
    public val awakeCount: Int,
    public val awakeMinutes: Int,
    public val offWristCount: Int,
    public val offWristMinutes: Int,
    public val gapCount: Int,
    public val gapMinutes: Int,
) {
    public data class StageSpan(
        public val start: Long,
        public val end: Long,
        public val stage: SleepStage,
    )

    public companion object {
        private const val MIN_GAP_SECONDS: Long = 60L

        public fun analyze(
            sessionStart: Long,
            sessionEnd: Long,
            stages: List<StageSpan>,
        ): SleepInterruptions {
            val total = (sessionEnd - sessionStart).coerceAtLeast(0L)
            if (total == 0L) {
                return SleepInterruptions(0, 0, 0, 0, 0, 0)
            }
            val clipped = stages.asSequence()
                .mapNotNull { span ->
                    val s = span.start.coerceIn(sessionStart, sessionEnd)
                    val e = span.end.coerceIn(sessionStart, sessionEnd)
                    if (e > s) StageSpan(s, e, span.stage) else null
                }
                .sortedWith(compareBy<StageSpan> { it.start }.thenBy { it.end })
                .toList()

            if (clipped.isEmpty()) {
                return SleepInterruptions(
                    awakeCount = 0,
                    awakeMinutes = 0,
                    offWristCount = 0,
                    offWristMinutes = 0,
                    gapCount = if (total >= MIN_GAP_SECONDS) 1 else 0,
                    gapMinutes = (total / 60L).toInt(),
                )
            }

            var awakeCount = 0
            var awakeSeconds = 0L
            var offWristCount = 0
            var offWristSeconds = 0L
            var prevStage: SleepStage? = null
            var prevEnd = sessionStart

            var gapCount = 0
            var gapSeconds = 0L
            var coverageCursor = sessionStart

            for (span in clipped) {
                val gap = span.start - coverageCursor
                if (gap >= MIN_GAP_SECONDS) {
                    gapCount++
                    gapSeconds += gap
                }
                if (span.end > coverageCursor) {
                    coverageCursor = span.end
                }

                val contiguous = prevStage == span.stage && (span.start - prevEnd) < MIN_GAP_SECONDS
                when (span.stage) {
                    SleepStage.AWAKE -> {
                        if (!contiguous) awakeCount++
                        awakeSeconds += span.end - span.start
                    }
                    SleepStage.OUT_OF_BED -> {
                        if (!contiguous) offWristCount++
                        offWristSeconds += span.end - span.start
                    }
                    else -> Unit
                }
                prevStage = span.stage
                prevEnd = maxOf(prevEnd, span.end)
            }

            val trailingGap = sessionEnd - coverageCursor
            if (trailingGap >= MIN_GAP_SECONDS) {
                gapCount++
                gapSeconds += trailingGap
            }

            return SleepInterruptions(
                awakeCount = awakeCount,
                awakeMinutes = (awakeSeconds / 60L).toInt(),
                offWristCount = offWristCount,
                offWristMinutes = (offWristSeconds / 60L).toInt(),
                gapCount = gapCount,
                gapMinutes = (gapSeconds / 60L).toInt(),
            )
        }
    }
}
