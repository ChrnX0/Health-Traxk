package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZonedDateTime

/** Associates a short reminder window with the local date on which it was scheduled. */
public object BedtimeWindow {
    public fun scheduledDay(now: ZonedDateTime, targetMinute: Int): LocalDate? {
        require(targetMinute in 0 until 1440)
        val current = now.hour * 60 + now.minute
        if (Math.floorMod(current - targetMinute, 1440) >= 30) return null
        return if (current < targetMinute) now.toLocalDate().minusDays(1) else now.toLocalDate()
    }
}
