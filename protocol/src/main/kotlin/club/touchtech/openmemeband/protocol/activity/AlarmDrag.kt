package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.ZoneId

/** Moving an alarm along the day's ribbon, and what each new time leaves for sleep. */
public object AlarmDrag {
    public const val STEP_MINUTES: Int = 5

    /** An alarm set for the very next minutes could ring before the band has taken it. */
    private const val AHEAD_SECONDS = 10 * 60L

    /**
     * The alarm that rings at [ring], [steps] of five minutes later (earlier when negative). It stays on its own
     * day, still to come after [now], and before noon if it was: past noon it would no longer end the night.
     */
    public fun move(ring: Long, steps: Int, now: Long, zone: ZoneId): Long {
        if (steps == 0) return ring
        val from = Instant.ofEpochSecond(ring).atZone(zone)
        val minute = from.hour * 60 + from.minute
        val last = if (minute < NOON) NOON - STEP_MINUTES else DAY - STEP_MINUTES
        val wanted = (Math.floorDiv(minute, STEP_MINUTES) + steps) * STEP_MINUTES
        val day = from.toLocalDate()
        fun at(m: Int) = day.atTime(m / 60, m % 60).atZone(zone).toEpochSecond()
        var to = wanted.coerceIn(0, last)
        while (to < last && at(to) < now + AHEAD_SECONDS) to += STEP_MINUTES
        return at(to)
    }

    /**
     * Minutes in bed until [ring], going to bed at the usual [bedtimeMinute] of the day, or [now] when that has
     * passed. Null when the usual bedtime isn't known.
     */
    public fun sleep(ring: Long, bedtimeMinute: Int?, now: Long, zone: ZoneId): Int? {
        if (bedtimeMinute == null) return null
        val end = Instant.ofEpochSecond(ring).atZone(zone)
        val sameDay = end.toLocalDate().atTime(bedtimeMinute / 60 % 24, bedtimeMinute % 60).atZone(zone)
        val bed = if (sameDay.isBefore(end)) sameDay else sameDay.minusDays(1)
        return ((ring - maxOf(bed.toEpochSecond(), now)) / 60).toInt().coerceAtLeast(0)
    }

    private const val NOON = 12 * 60
    private const val DAY = 24 * 60
}
