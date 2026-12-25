package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.ZoneOffset

public data class SleepTimingSample(val start: Long, val end: Long, val offsetSeconds: Int)
public data class SleepDayPattern(val bedtime: SleepTiming, val wake: SleepTiming, val midpoint: SleepTiming)
public data class SleepWeekPattern(val work: SleepDayPattern, val off: SleepDayPattern) {
    public companion object {
        /** Groups by the date of waking at the recorded offset, of work or off by the [calendar], requiring three nights per group. */
        public fun from(samples: List<SleepTimingSample>, calendar: WorkCalendar): SleepWeekPattern? {
            val groups = samples.filter { it.end > it.start && it.offsetSeconds in -64_800..64_800 }.groupBy {
                calendar.kind(Instant.ofEpochSecond(it.end).atOffset(ZoneOffset.ofTotalSeconds(it.offsetSeconds)).toLocalDate())
            }
            fun pattern(kind: DayKind): SleepDayPattern? {
                val nights = groups[kind].orEmpty()
                val bed = SleepTiming.from(nights.map { SleepTiming.localMinute(it.start, it.offsetSeconds) }) ?: return null
                val wake = SleepTiming.from(nights.map { SleepTiming.localMinute(it.end, it.offsetSeconds) }) ?: return null
                val middle = SleepTiming.from(nights.map { SleepTiming.localMinute(it.start + (it.end - it.start) / 2, it.offsetSeconds) }) ?: return null
                return SleepDayPattern(bed, wake, middle)
            }
            return SleepWeekPattern(pattern(DayKind.WORK) ?: return null, pattern(DayKind.OFF) ?: return null)
        }
    }
}
