package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZoneId

/** Half-open epoch-second bounds of a calendar day in the chosen time zone. */
public object LocalDayWindow {
    public fun bounds(date: LocalDate, zone: ZoneId): Pair<Long, Long> =
        date.atStartOfDay(zone).toEpochSecond() to date.plusDays(1).atStartOfDay(zone).toEpochSecond()
}
