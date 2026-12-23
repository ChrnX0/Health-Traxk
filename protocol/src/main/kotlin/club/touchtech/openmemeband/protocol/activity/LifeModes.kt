package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.BandAlarm
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** A stretch of days that isn't ordinary life. */
public enum class LifeMode { SICK, TRAVEL, SHIFT }

/**
 * A mode changes several things at once and always has a last day. What lives on the phone (goals, silence)
 * ends by itself; what was changed on the band goes back only when the user taps, so until then it is owed.
 */
public object LifeModes {
    /** Epoch days, both ends included. [alarms] are the ids switched off on the band; [sensors] says a sensor profile was put on it. */
    public data class Period(
        val id: String,
        val mode: LifeMode,
        val from: Long,
        val to: Long,
        val silence: Boolean = false,
        val alarms: List<Int> = emptyList(),
        val sensors: Boolean = false,
        /** The user was told on the last day that the band still has to be put back. */
        val reminded: Boolean = false,
        /** What the clock showed as it began. Null for one from before this was noted. */
        val since: LocalDateTime? = null,
    ) {
        public val owed: Boolean get() = alarms.isNotEmpty() || sensors

        public fun covers(day: Long): Boolean = day in from..to

        /**
         * Which of [alarms] the band should have on again [now], given the ones it has ([held]): not one that rings once
         * and whose time went by meanwhile, which would ring on a day nobody asked for.
         */
        public fun toSwitchOn(held: List<BandAlarm>, now: LocalDateTime): List<Int> {
            // Without the hour, only what is sure to have gone by: an alarm still to come must not be left off.
            val start = since ?: LocalDate.ofEpochDay(from).atTime(LocalTime.MAX)
            return alarms - held.filter { it.rangSince(start, now) }.mapNotNull { it.id }.toSet()
        }
    }

    public fun active(periods: List<Period>, day: Long): Period? = periods.lastOrNull { it.covers(day) }

    /** Over, but with something on the band still as the mode left it. */
    public fun toPutBack(periods: List<Period>, day: Long): Period? = periods.lastOrNull { it.owed && it.to < day }

    /** Ends today: from the next look on it covers no day after yesterday. */
    public fun end(period: Period, today: Long): Period = period.copy(to = minOf(period.to, today - 1))

    /** When to say that alarms and measuring are still changed: the evening of the last day, in time for the next morning. */
    public fun remindAt(period: Period, zone: ZoneId): Long? =
        if (!period.owed || period.reminded) null else LocalDate.ofEpochDay(period.to).atTime(REMIND_HOUR, 0).atZone(zone).toEpochSecond()

    /** The days of each mode, for the diary and the discoveries. Days still to come are left out. */
    public fun days(periods: List<Period>, today: Long): Map<Long, Set<LifeMode>> = buildMap<Long, Set<LifeMode>> {
        periods.forEach { p -> for (day in p.from..minOf(p.to, today)) put(day, get(day).orEmpty() + p.mode) }
    }

    public const val REMIND_HOUR: Int = 19
}
