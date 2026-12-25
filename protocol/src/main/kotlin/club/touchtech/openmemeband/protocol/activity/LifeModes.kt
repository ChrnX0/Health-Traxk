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
    /**
     * An alarm that a mode switched off: the [id] it had then, and what it has been, the newest first. The band gives another number to an
     * alarm that is changed, and the one it had to the next that comes, so it is known by what it is. Only one from before this was noted has
     * nothing in [was], and goes by its number. When the mode ends, a [settled] one needs nothing: the band last had it on again, or it rings
     * once and its time went by.
     */
    public data class Off(val id: Int, val was: List<Was> = emptyList(), val settled: Boolean = false)

    /** What an alarm has been from [since] on. Its id and whether it is on don't count. */
    public data class Was(val alarm: BandAlarm, val since: LocalDateTime)

    /** Which of the band's alarms to switch [on] again, each by what a mode switched off, and how many of those it no longer has as they were. */
    public data class Back(val on: Map<Off, BandAlarm>, val gone: Int)

    /** Epoch days, both ends included. [alarms] were switched off on the band; [sensors] says a sensor profile was put on it. */
    public data class Period(
        val id: String,
        val mode: LifeMode,
        val from: Long,
        val to: Long,
        val silence: Boolean = false,
        val alarms: List<Off> = emptyList(),
        val sensors: Boolean = false,
        /** The user was told on the last day that the band still has to be put back. */
        val reminded: Boolean = false,
        /** What the clock showed as it began. Null for one from before this was noted. */
        val since: LocalDateTime? = null,
        /** The band that was changed, by the name the app has for it. Null for one from before this was noted. */
        val band: String? = null,
    ) {
        /** Whether something on the band is still as the mode left it, as far as the app knows. */
        public val owed: Boolean get() = alarms.any { !it.settled } || sensors

        /** Whether the mode changed something on the band that has to be looked at as it ends, put back by hand or not. */
        public val touched: Boolean get() = alarms.isNotEmpty() || sensors

        public fun covers(day: Long): Boolean = day in from..to

        /**
         * How to put [alarms] back [now], on a band that has the ones in [held]: not one that rings once and whose time went by
         * meanwhile, which would ring on a day nobody asked for.
         */
        public fun back(held: List<BandAlarm>, now: LocalDateTime): Back {
            val places = places(held)
            val on = places.mapNotNull { place -> place.alarm?.takeUnless { it.rangSince(place.since, now) }?.let { place.off to it } }.toMap()
            return Back(on, gone = places.count { it.alarm == null && !it.off.settled })
        }

        /**
         * The same mode once the band has told, [now], that its alarms are the ones in [held]. One that is on for a night of these days and off
         * again is to be on after them. After the last day, one that was on again is the person's own to switch off, and is no longer in here.
         */
        public fun told(held: List<BandAlarm>, now: LocalDateTime): Period {
            val over = to < now.toLocalDate().toEpochDay()
            val open = places(held).filterNot { over && it.off.settled }
                .map { place -> place.off.copy(settled = place.alarm?.let { it.enabled || it.rangSince(place.since, now) } ?: place.off.settled) }
            return copy(alarms = open.filterNot { over && it.settled })
        }

        /** The same mode once the app has asked for [from], one of those the band has in [held], to be [to]. The band may still not take it. */
        public fun changed(held: List<BandAlarm>, from: BandAlarm, to: Was): Period {
            val place = places(held).firstOrNull { it.alarm == from } ?: return this
            val was = listOf(to) + place.off.was.ifEmpty { listOf(Was(from, place.since)) }
            return copy(alarms = alarms.map { if (it == place.off) it.copy(was = was) else it })
        }

        private class Place(val off: Off, val alarm: BandAlarm?, val since: LocalDateTime)

        /** Where each of [alarms] is among the ones in [held], and since when it is like that. */
        private fun places(held: List<BandAlarm>): List<Place> {
            // Without the hour, only what is sure to have gone by: an alarm still to come must not be left off.
            val start = since ?: LocalDate.ofEpochDay(from).atTime(LocalTime.MAX)
            val left = held.toMutableList()
            return alarms.map { off ->
                val found = if (off.was.isEmpty()) {
                    left.firstOrNull { it.id == off.id }?.let { it to start }
                } else {
                    off.was.firstNotNullOfOrNull { own -> left.firstOrNull { it.copy(enabled = own.alarm.enabled).sameAs(own.alarm) }?.let { it to own.since } }
                }
                found?.let { left -= it.first }
                Place(off, found?.first, found?.second ?: start)
            }
        }
    }

    public fun active(periods: List<Period>, day: Long): Period? = periods.lastOrNull { it.covers(day) }

    /** Over, but with something on the band still as the mode left it. */
    public fun toPutBack(periods: List<Period>, day: Long): Period? = periods.lastOrNull { it.owed && it.to < day }

    /** The stretches over by [day], newest first. One ended on its first day covers none, and one still owed is told apart ([toPutBack]). */
    public fun over(periods: List<Period>, day: Long): List<Period> =
        periods.filter { it.from <= it.to && it.to < day && !it.owed }.sortedByDescending { it.from }

    /** Whether every day from [from] to [to] is marked with [mode] already. */
    public fun covered(periods: List<Period>, mode: LifeMode, from: Long, to: Long): Boolean =
        (from..to).all { day -> periods.any { it.mode == mode && it.covers(day) } }

    /** Ends today: from the next look on it covers no day after yesterday. */
    public fun end(period: Period, today: Long): Period = period.copy(to = minOf(period.to, today - 1))

    /**
     * When to look whether alarms and measuring are still changed, and say so: the evening of the last day, in time for the next morning.
     * What is put back by hand before that may be changed once more by then.
     */
    public fun remindAt(period: Period, zone: ZoneId): Long? =
        if (!period.touched || period.reminded) null else LocalDate.ofEpochDay(period.to).atTime(REMIND_HOUR, 0).atZone(zone).toEpochSecond()

    /** The days of each mode, for the diary and the discoveries. Days still to come are left out. */
    public fun days(periods: List<Period>, today: Long): Map<Long, Set<LifeMode>> = buildMap<Long, Set<LifeMode>> {
        periods.forEach { p -> for (day in p.from..minOf(p.to, today)) put(day, get(day).orEmpty() + p.mode) }
    }

    public const val REMIND_HOUR: Int = 19
}
