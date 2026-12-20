package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * Compares weekday vs weekend bedtime, wake time, and sleep midpoint ("social jetlag").
 * Idea 024: Weekly regularity using circular midnight-safe minute arithmetic.
 */
public data class SleepRegularity(
    val weekdayCount: Int,
    val weekendCount: Int,
    val weekdayBedtimeMinute: Int?,
    val weekendBedtimeMinute: Int?,
    val weekdayWakeMinute: Int?,
    val weekendWakeMinute: Int?,
    val midpointShiftMinutes: Int?,
) {
    public data class Night(
        val startEpochSeconds: Long,
        val endEpochSeconds: Long,
        val tzOffsetSeconds: Int,
        val isWeekendWake: Boolean,
    )

    public companion object {
        private const val DAY = 24 * 60

        public fun compute(nights: List<Night>): SleepRegularity {
            val weekdays = nights.filterNot { it.isWeekendWake }
            val weekends = nights.filter { it.isWeekendWake }
            val weekdayBed = SleepTiming.from(weekdays.map { SleepTiming.localMinute(it.startEpochSeconds, it.tzOffsetSeconds) })
            val weekendBed = SleepTiming.from(weekends.map { SleepTiming.localMinute(it.startEpochSeconds, it.tzOffsetSeconds) })
            val weekdayWake = SleepTiming.from(weekdays.map { SleepTiming.localMinute(it.endEpochSeconds, it.tzOffsetSeconds) })
            val weekendWake = SleepTiming.from(weekends.map { SleepTiming.localMinute(it.endEpochSeconds, it.tzOffsetSeconds) })
            val weekdayMid = SleepTiming.from(weekdays.map { midpointMinute(it) })
            val weekendMid = SleepTiming.from(weekends.map { midpointMinute(it) })
            val shift = if (weekdayMid != null && weekendMid != null) {
                abs(signedDifference(weekendMid.typicalMinute, weekdayMid.typicalMinute))
            } else null
            return SleepRegularity(
                weekdayCount = weekdays.size,
                weekendCount = weekends.size,
                weekdayBedtimeMinute = weekdayBed?.typicalMinute,
                weekendBedtimeMinute = weekendBed?.typicalMinute,
                weekdayWakeMinute = weekdayWake?.typicalMinute,
                weekendWakeMinute = weekendWake?.typicalMinute,
                midpointShiftMinutes = shift,
            )
        }

        private fun midpointMinute(night: Night): Int {
            val mid = night.startEpochSeconds + (night.endEpochSeconds - night.startEpochSeconds) / 2L
            return SleepTiming.localMinute(mid, night.tzOffsetSeconds)
        }

        private fun signedDifference(value: Int, reference: Int): Int =
            Math.floorMod(value - reference + DAY / 2, DAY) - DAY / 2
    }
}
