package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset

public data class SleepTimingSample(val start: Long, val end: Long, val offsetSeconds: Int)
public data class SleepDayPattern(val bedtime: SleepTiming, val wake: SleepTiming, val midpoint: SleepTiming)
public data class SleepWeekPattern(val weekdays: SleepDayPattern, val weekends: SleepDayPattern) {
    public companion object {
        /** Groups by the date of waking at the recorded offset, requiring three nights per group. */
        public fun from(samples: List<SleepTimingSample>): SleepWeekPattern? {
            val groups = samples.filter { it.end > it.start && it.offsetSeconds in -64_800..64_800 }.groupBy {
                val day = Instant.ofEpochSecond(it.end).atOffset(ZoneOffset.ofTotalSeconds(it.offsetSeconds)).dayOfWeek
                day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
            }
            fun pattern(weekend: Boolean): SleepDayPattern? {
                val nights = groups[weekend].orEmpty()
                val bed = SleepTiming.from(nights.map { SleepTiming.localMinute(it.start, it.offsetSeconds) }) ?: return null
                val wake = SleepTiming.from(nights.map { SleepTiming.localMinute(it.end, it.offsetSeconds) }) ?: return null
                val middle = SleepTiming.from(nights.map { SleepTiming.localMinute(it.start + (it.end - it.start) / 2, it.offsetSeconds) }) ?: return null
                return SleepDayPattern(bed, wake, middle)
            }
            return SleepWeekPattern(pattern(false) ?: return null, pattern(true) ?: return null)
        }
    }
}
