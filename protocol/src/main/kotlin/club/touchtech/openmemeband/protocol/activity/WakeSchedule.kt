package club.touchtech.openmemeband.protocol.activity

import java.time.LocalTime
import java.time.ZonedDateTime

/** The mask uses Monday as bit zero and Sunday as bit six. */
public object WakeSchedule {
    public const val ALL_DAYS: Int = 0x7f

    public fun isInWindow(now: ZonedDateTime, wake: LocalTime, days: Int, windowSeconds: Int = 4 * 3600): Boolean {
        if (windowSeconds <= 0 || windowSeconds > 24 * 3600) return false
        val elapsed = Math.floorMod(now.toLocalTime().toSecondOfDay() - wake.toSecondOfDay(), 24 * 3600)
        if (elapsed >= windowSeconds) return false
        val wakeDate = if (now.toLocalTime() < wake) now.toLocalDate().minusDays(1) else now.toLocalDate()
        return days and (1 shl (wakeDate.dayOfWeek.value - 1)) != 0
    }
}
