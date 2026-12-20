package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZoneId

/** Half-open epoch-second window for a calendar date, including offset transitions. */
public object LocalDayWindow {
    public fun bounds(date: LocalDate, zone: ZoneId): Pair<Long, Long> =
        date.atStartOfDay(zone).toEpochSecond() to date.plusDays(1).atStartOfDay(zone).toEpochSecond()
}
