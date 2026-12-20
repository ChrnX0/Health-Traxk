package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * Generates up to three deterministic, locally computed morning observations with explicit
 * numeric evidence linking each statement to the synced measurements that support it.
 */
public object MorningSummary {
    public enum class Kind {
        SLEEP_SHORT,
        SLEEP_LONG,
        SLEEP_ON_TARGET,
        SLEEP_MISSING,
        BEDTIME_LATE,
        BEDTIME_EARLY,
        BEDTIME_CLOSE,
        COVERAGE_LOW,
        COVERAGE_GOOD,
    }

    public data class Observation(
        val kind: Kind,
        val primaryMinutes: Int = 0,
        val referenceMinutes: Int = 0,
        val coveragePercent: Int = 0,
        val gapCount: Int = 0,
        val sampleCount: Int = 0,
        val evidence: String,
    )

    public fun build(
        recordedSleepMinutes: Int?,
        sleepBaseline: SleepBaseline?,
        sleepStartEpochSeconds: Long,
        tzOffsetSeconds: Int,
        timing: SleepTiming?,
        confidence: SleepConfidence?,
    ): List<Observation> {
        val out = mutableListOf<Observation>()

        // 1. Duration vs personal 14-day median
        when {
            recordedSleepMinutes == null || recordedSleepMinutes <= 0 -> out += Observation(
                kind = Kind.SLEEP_MISSING,
                evidence = "stages_minutes=null",
            )
            sleepBaseline != null -> {
                val delta = recordedSleepMinutes - sleepBaseline.medianMinutes
                val kind = when {
                    delta <= -30 -> Kind.SLEEP_SHORT
                    delta >= 30 -> Kind.SLEEP_LONG
                    else -> Kind.SLEEP_ON_TARGET
                }
                out += Observation(
                    kind = kind,
                    primaryMinutes = abs(delta),
                    referenceMinutes = sleepBaseline.medianMinutes,
                    sampleCount = sleepBaseline.nights,
                    evidence = "night=${recordedSleepMinutes}m; median=${sleepBaseline.medianMinutes}m; n=${sleepBaseline.nights}",
                )
            }
        }

        // 2. Bedtime regularity vs typical start
        if (timing != null) {
            val localMin = SleepTiming.localMinute(sleepStartEpochSeconds, tzOffsetSeconds)
            val diff = timing.difference(localMin)
            val threshold = maxOf(30, timing.usualDeviationMinutes)
            val kind = when {
                diff >= threshold -> Kind.BEDTIME_LATE
                diff <= -threshold -> Kind.BEDTIME_EARLY
                else -> Kind.BEDTIME_CLOSE
            }
            out += Observation(
                kind = kind,
                primaryMinutes = abs(diff),
                referenceMinutes = timing.typicalMinute,
                sampleCount = timing.nights,
                evidence = "start_min=$localMin; typical_min=${timing.typicalMinute}; diff=${diff}m; n=${timing.nights}",
            )
        }

        // 3. Stage coverage / confidence
        if (confidence != null && confidence.level != SleepConfidence.Level.NONE) {
            val kind = if (confidence.coveragePercent < 80 || confidence.gapCount >= 2) Kind.COVERAGE_LOW else Kind.COVERAGE_GOOD
            out += Observation(
                kind = kind,
                coveragePercent = confidence.coveragePercent,
                gapCount = confidence.gapCount,
                evidence = "coverage=${confidence.coveragePercent}%; gaps=${confidence.gapCount}; missing=${confidence.missingMinutes}m",
            )
        }

        return out.take(3)
    }
}
