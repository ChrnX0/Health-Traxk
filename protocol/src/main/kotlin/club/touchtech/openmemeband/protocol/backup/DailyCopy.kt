package club.touchtech.openmemeband.protocol.backup

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** When the automatic copy goes. It holds the whole history, so one a day has to do, however many times new data comes in. */
public object DailyCopy {
    private const val HOUR_MS = 3_600_000L

    /** One just before midnight and one just after would be the same copy, and one that failed fails again a minute later. */
    private const val APART_MS = 6 * HOUR_MS
    private const val LATE_MS = 48 * HOUR_MS

    /**
     * Whether it is time for a copy: the last one was made at [copied], and one was last tried at [tried], in milliseconds. The clock may
     * have been set back since, by a little or by years.
     */
    public fun due(copied: Long?, tried: Long?, now: Long, zone: ZoneId): Boolean {
        fun day(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        if (listOfNotNull(copied, tried).any { abs(now - it) < APART_MS }) return false
        return copied == null || day(copied) != day(now)
    }

    /** Whether a copy has waited so long for Wi-Fi that it may go over any network. */
    public fun late(copied: Long?, now: Long): Boolean = copied == null || abs(now - copied) >= LATE_MS
}
