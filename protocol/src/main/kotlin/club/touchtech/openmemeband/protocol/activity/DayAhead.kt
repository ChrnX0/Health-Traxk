package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.HolidayYear
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** What is still to come on the ribbon: only things with a time of their own. */
public object DayAhead {
    public enum class Kind { MEETING, WORKOUT, BEDTIME, ALARM }

    /** [title] is the user's own text (a meeting's name), empty for the others. [sport] is only given for workouts. [onPhone] is an alarm of the phone, not of the band. */
    public data class Item(
        val kind: Kind,
        val start: Long,
        val end: Long? = null,
        val title: String = "",
        val sport: Int? = null,
        val onPhone: Boolean = false,
    )

    /**
     * When [alarm] next rings after [now], on a band that holds [calendar]. Null when it is off, has no day to ring on,
     * or repeats in a way only the app that set it knows ([AlarmRepeat.OTHER]): a guess here would promise sleep that
     * may not be there.
     */
    public fun nextRing(alarm: BandAlarm, now: ZonedDateTime, calendar: List<HolidayYear>): Long? {
        if (!alarm.enabled) return null
        val time = LocalTime.of(alarm.hour, alarm.minute)
        return (0L..MOST_DAYS_OFF).asSequence().map { now.toLocalDate().plusDays(it) }
            .filter { alarm.ringsOn(it, calendar) == true }
            .map { it.atTime(time).atZone(now.zone).toEpochSecond() }
            .firstOrNull { it > now.toEpochSecond() }
    }

    /** The alarm that rings first, with when. */
    public fun next(alarms: List<BandAlarm>, now: ZonedDateTime, calendar: List<HolidayYear>): Pair<BandAlarm, Long>? =
        alarms.mapNotNull { a -> nextRing(a, now, calendar)?.let { a to it } }.minByOrNull { it.second }

    /** The next time the clock shows [minuteOfDay], within the coming day. */
    public fun nextAt(minuteOfDay: Int, now: ZonedDateTime): Long {
        val time = LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60)
        val today = now.toLocalDate().atTime(time).atZone(now.zone).toEpochSecond()
        return if (today > now.toEpochSecond()) today else now.toLocalDate().plusDays(1).atTime(time).atZone(now.zone).toEpochSecond()
    }

    /**
     * The next time somebody usually goes to bed. [usual] is the minute at which they do before a given day, which on the eve of a day off
     * is another one than on that of a day of work; from noon on it belongs to the evening before that day.
     */
    public fun nextBedtime(now: ZonedDateTime, usual: (LocalDate) -> Int?): Long? = (0L..2L).firstNotNullOfOrNull { ahead ->
        val day = now.toLocalDate().plusDays(ahead)
        usual(day)?.let { minute ->
            day.minusDays(if (minute < NOON) 0 else 1).atTime(minute / 60, minute % 60).atZone(now.zone).toEpochSecond()
        }?.takeIf { it > now.toEpochSecond() }
    }

    /** Midnight, or the alarm that ends the coming night when it rings before noon tomorrow. */
    public fun end(now: ZonedDateTime, alarm: Long?): Long {
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        return alarm?.takeIf { it > midnight.toEpochSecond() && it <= midnight.plusHours(12).toEpochSecond() }?.let { it + TAIL_SECONDS } ?: midnight.toEpochSecond()
    }

    private const val TAIL_SECONDS = 1800L
    private const val NOON = 12 * 60

    /** How far ahead an alarm for working days is looked for. */
    private const val MOST_DAYS_OFF = 366L
}

/**
 * Where each moment sits on a ribbon whose past is drawn to scale and whose future is compressed.
 * Lengths are in the drawing's own unit.
 */
public class RibbonScale(
    public val start: Long,
    /** Where the scale changes; the end itself for a day that is over. */
    public val now: Long,
    public val end: Long,
    private val pastPerHour: Float,
    private val aheadPerHour: Float,
) {
    public val nowAt: Float get() = (now - start) / 3600f * pastPerHour
    public val length: Float get() = nowAt + (end - now) / 3600f * aheadPerHour

    public fun at(time: Long): Float =
        if (time <= now) (time - start) / 3600f * pastPerHour else nowAt + (time - now) / 3600f * aheadPerHour

    public fun time(at: Float): Long =
        if (at <= nowAt) start + (at / pastPerHour * 3600).toLong() else now + ((at - nowAt) / aheadPerHour * 3600).toLong()
}

/** Puts labels beside a ribbon without overlaps, each as close to its own moment as the others allow. */
public object RibbonLabels {
    /**
     * [wanted] are the tops the labels would like, in order; each takes its own of [sizes]. The result keeps the order and
     * stays within [length] whenever they fit in it.
     */
    public fun place(wanted: List<Float>, sizes: List<Float>, length: Float): List<Float> {
        val tops = FloatArray(wanted.size)
        var free = 0f
        wanted.forEachIndexed { i, top ->
            tops[i] = maxOf(top, free)
            free = tops[i] + sizes[i]
        }
        // What ran past the end is pushed back up, and pushes the ones above it.
        var limit = maxOf(length, sizes.sum())
        for (i in tops.indices.reversed()) {
            tops[i] = minOf(tops[i], limit - sizes[i])
            limit = tops[i]
        }
        return tops.toList()
    }

    /**
     * The indices to keep, in order, of labels that take [sizes] beside a ribbon of [length]: lower [ranks] first, then the
     * earlier one, and always one.
     */
    public fun keep(ranks: List<Int>, sizes: List<Float>, length: Float): List<Int> {
        val kept = mutableListOf<Int>()
        for (i in ranks.indices.sortedWith(compareBy({ ranks[it] }, { it }))) {
            if (kept.isEmpty() || kept.sumOf { sizes[it].toDouble() } + sizes[i] <= length) kept += i
        }
        return kept.sorted()
    }
}
