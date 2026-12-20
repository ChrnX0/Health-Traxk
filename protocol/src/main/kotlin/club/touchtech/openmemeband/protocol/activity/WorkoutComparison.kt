package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * Compares a workout against the most recent earlier workout of the same sport with similar
 * distance (or similar duration for indoor/non-distance workouts).
 * Idea 058: Same-route / comparable workout comparison.
 */
public data class WorkoutComparison(
    public val previousStart: Long,
    public val distanceDeltaMeters: Int?,
    public val durationDeltaSeconds: Int,
    public val paceDeltaSecondsPerKm: Int?,
    public val avgHrDeltaBpm: Int?,
) {
    public data class Entry(
        public val start: Long,
        public val sport: Int,
        public val durationSeconds: Int,
        public val distanceMeters: Int?,
        public val avgPaceSecondsPerKm: Int?,
        public val avgHr: Int?,
    )

    public companion object {
        private const val SIMILARITY_RATIO: Double = 0.20

        public fun compareWithPrevious(current: Entry, history: List<Entry>): WorkoutComparison? {
            val curDist = current.distanceMeters?.takeIf { it > 0 }
            val match = history
                .asSequence()
                .filter { it.start < current.start && it.sport == current.sport }
                .filter { prev ->
                    val prevDist = prev.distanceMeters?.takeIf { it > 0 }
                    if (curDist != null && prevDist != null) {
                        abs(prevDist - curDist).toDouble() / curDist.toDouble() <= SIMILARITY_RATIO
                    } else if (curDist == null && current.durationSeconds > 0 && prev.durationSeconds > 0) {
                        abs(prev.durationSeconds - current.durationSeconds).toDouble() / current.durationSeconds.toDouble() <= SIMILARITY_RATIO
                    } else {
                        false
                    }
                }
                .maxByOrNull { it.start }
                ?: return null

            val distanceDelta = if (curDist != null && match.distanceMeters != null && match.distanceMeters > 0) {
                curDist - match.distanceMeters
            } else {
                null
            }
            val paceDelta = if (current.avgPaceSecondsPerKm != null && match.avgPaceSecondsPerKm != null) {
                current.avgPaceSecondsPerKm - match.avgPaceSecondsPerKm
            } else {
                null
            }
            val hrDelta = if (current.avgHr != null && match.avgHr != null) {
                current.avgHr - match.avgHr
            } else {
                null
            }

            return WorkoutComparison(
                previousStart = match.start,
                distanceDeltaMeters = distanceDelta,
                durationDeltaSeconds = current.durationSeconds - match.durationSeconds,
                paceDeltaSecondsPerKm = paceDelta,
                avgHrDeltaBpm = hrDelta,
            )
        }
    }
}
