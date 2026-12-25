package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Generates up to three deterministic, locally computed morning observations with explicit
 * numeric evidence linking each statement to the synced measurements that support it.
 */
public object MorningSummary {
    public enum class Kind {
        SLEEP_SHORT,
        SLEEP_LONG,
        SLEEP_ON_TARGET,

        /** Only how long it was: there is no usual yet to hold it against. */
        SLEEP_MEASURED,
        SLEEP_MISSING,
        BEDTIME_LATE,
        BEDTIME_EARLY,
        BEDTIME_CLOSE,
        COVERAGE_LOW,
        COVERAGE_GOOD,
    }

    public data class Observation(
        val kind: Kind,
        /** What this night measured: minutes asleep, or the local minute of day sleep started. */
        val measuredMinutes: Int = 0,
        val primaryMinutes: Int = 0,
        val referenceMinutes: Int = 0,
        /** Minutes asleep that are usual, for the kinds about the duration. */
        val usualRange: IntRange = IntRange.EMPTY,
        /** The kind of day that duration, or the bedtime, is usual before, when only before that one. */
        val usualOf: DayKind? = null,
        val coveragePercent: Int = 0,
        val gapCount: Int = 0,
        val missingMinutes: Int = 0,
        val sampleCount: Int = 0,
    )

    public fun build(
        recordedSleepMinutes: Int?,
        usualSleep: PersonalRange?,
        sleepStartEpochSeconds: Long,
        tzOffsetSeconds: Int,
        timing: SleepTiming?,
        confidence: SleepConfidence?,
    ): List<Observation> {
        val out = mutableListOf<Observation>()

        // 1. Duration vs what is usual for this person
        when {
            recordedSleepMinutes == null || recordedSleepMinutes <= 0 -> out += Observation(kind = Kind.SLEEP_MISSING)
            usualSleep != null -> {
                val typical = usualSleep.typical.value.roundToInt()
                out += Observation(
                    kind = when (usualSleep.position(recordedSleepMinutes.toDouble())) {
                        PersonalRange.Position.BELOW -> Kind.SLEEP_SHORT
                        PersonalRange.Position.WITHIN -> Kind.SLEEP_ON_TARGET
                        PersonalRange.Position.ABOVE -> Kind.SLEEP_LONG
                    },
                    primaryMinutes = abs(recordedSleepMinutes - typical),
                    referenceMinutes = typical,
                    usualRange = usualSleep.low.roundToInt()..usualSleep.high.roundToInt(),
                    usualOf = usualSleep.of,
                    sampleCount = usualSleep.typical.nights,
                    measuredMinutes = recordedSleepMinutes,
                )
            }
            else -> out += Observation(kind = Kind.SLEEP_MEASURED, measuredMinutes = recordedSleepMinutes)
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
                usualOf = timing.of,
                sampleCount = timing.nights,
                measuredMinutes = localMin,
            )
        }

        // 3. Stage coverage / confidence
        if (confidence != null && confidence.level != SleepConfidence.Level.NONE) {
            val kind = if (confidence.coveragePercent < 80 || confidence.gapCount >= 2) Kind.COVERAGE_LOW else Kind.COVERAGE_GOOD
            out += Observation(
                kind = kind,
                coveragePercent = confidence.coveragePercent,
                gapCount = confidence.gapCount,
                missingMinutes = confidence.missingMinutes,
            )
        }

        return out.take(3)
    }
}
