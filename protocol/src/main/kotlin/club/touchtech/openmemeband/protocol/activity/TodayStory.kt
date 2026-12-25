package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** What Today opens with: one conclusion for this hour, the number behind it and the user's own normal beside it. */
public object TodayStory {
    /** The part of the day, which picks the question worth answering now. */
    public enum class Phase { MORNING, DAY, EVENING, NIGHT }

    public fun phase(hour: Int): Phase = when (hour) {
        in 5..10 -> Phase.MORNING
        in 11..17 -> Phase.DAY
        in 18..20 -> Phase.EVENING
        else -> Phase.NIGHT
    }

    /** What a number is held against: nine in ten of the user's own nights for the sleep, only the middle half of the days for the steps ([DayPace.usual]). */
    public data class Normal(
        public val low: Double, public val typical: Double, public val high: Double,
        /** The kind of day it was taken from, when only from one. */
        public val of: DayKind? = null,
    )

    public enum class Kind {
        SLEPT_LESS, SLEPT_USUAL, SLEPT_MORE,

        /** A night with too little history to say how it compares. */
        SLEPT,

        /** A night the band sent without stages: the value is the minutes in bed, not asleep. */
        IN_BED,
        NO_NIGHT,
        MOVED_LESS, MOVED_USUAL, MOVED_MORE, MOVED,

        /** The value is the minutes until it starts. */
        WORKOUT_NEXT,

        /** The value is the minutes left until the alarm. */
        SLEEP_LEFT,

        /** No alarm known: the value is the usual bedtime, in minutes after midnight. */
        BEDTIME,
        NOTHING,
    }

    public data class Headline(public val kind: Kind, public val value: Int = 0, public val normal: Normal? = null)

    public data class Facts(
        val sleptMinutes: Int? = null,
        /** What [sleptMinutes] is held against: the range of the user's own nights. */
        val sleepNormal: Normal? = null,
        /** Known when [sleptMinutes] isn't, for a night without stages. */
        val inBedMinutes: Int? = null,
        /** Steps up to now, or of the whole day for a past one. */
        val steps: Int? = null,
        /** What the user's days had by the same minute. */
        val stepsNormal: Normal? = null,
        val workoutAt: Long? = null,
        val alarmAt: Long? = null,
        /** When the user usually goes to bed, for what is said of the night to come. */
        val bedtimeMinute: Int? = null,
    )

    /** A workout this close is what matters most, whatever the hour. */
    private const val WORKOUT_SOON_SECONDS = 3 * 3600L

    /** Further away than this, an alarm is not the one that ends the coming night. */
    private const val ALARM_NIGHT_SECONDS = 14 * 3600L

    public fun now(facts: Facts, now: Long, zone: ZoneId): Headline {
        val phase = phase(Instant.ofEpochSecond(now).atZone(zone).hour)
        facts.workoutAt?.takeIf { phase != Phase.NIGHT && it - now in 0..WORKOUT_SOON_SECONDS }
            ?.let { return Headline(Kind.WORKOUT_NEXT, ((it - now) / 60).toInt()) }
        return when (phase) {
            Phase.MORNING -> night(facts) ?: bed(facts) ?: Headline(Kind.NO_NIGHT)
            Phase.DAY, Phase.EVENING -> movement(facts) ?: night(facts) ?: bed(facts) ?: Headline(Kind.NOTHING)
            Phase.NIGHT -> {
                val alarm = facts.alarmAt?.takeIf { it - now in 1..ALARM_NIGHT_SECONDS }
                when {
                    alarm != null -> Headline(Kind.SLEEP_LEFT, ((alarm - now) / 60).toInt())
                    facts.bedtimeMinute != null -> Headline(Kind.BEDTIME, facts.bedtimeMinute)
                    else -> movement(facts) ?: Headline(Kind.NOTHING)
                }
            }
        }
    }

    /** A day that is over is told by its night, or by its movement without one. */
    public fun past(facts: Facts): Headline = night(facts) ?: movement(facts) ?: bed(facts) ?: Headline(Kind.NOTHING)

    private fun night(f: Facts): Headline? {
        val slept = f.sleptMinutes?.takeIf { it > 0 } ?: return null
        val normal = f.sleepNormal ?: return Headline(Kind.SLEPT, slept)
        return Headline(compare(slept, normal, Kind.SLEPT_LESS, Kind.SLEPT_USUAL, Kind.SLEPT_MORE), slept, normal)
    }

    private fun bed(f: Facts): Headline? = f.inBedMinutes?.takeIf { it > 0 }?.let { Headline(Kind.IN_BED, it) }

    private fun movement(f: Facts): Headline? {
        val steps = f.steps ?: return null
        val normal = f.stepsNormal ?: return Headline(Kind.MOVED, steps)
        return Headline(compare(steps, normal, Kind.MOVED_LESS, Kind.MOVED_USUAL, Kind.MOVED_MORE), steps, normal)
    }

    /** Held against the limits as the pages write them, whole: a night of 6h 40m is not less than "6h 40m – 7h 20m". */
    private fun compare(value: Int, normal: Normal, below: Kind, within: Kind, above: Kind): Kind = when {
        value < normal.low.roundToInt() -> below
        value > normal.high.roundToInt() -> above
        else -> within
    }
}

/** How far into their steps the user usually is at each time of day, on a day of work and on a day off. */
public class DayPace private constructor(private val past: List<Past>, private val calendar: WorkCalendar) {
    /** [slots] are null when it isn't known at which hours the [steps] were walked. */
    private class Past(val kind: DayKind, val steps: Int, val slots: IntArray?) {
        fun before(slot: Int): Int? = if (slot == SLOTS) steps else slots?.get(slot)
    }

    /**
     * The middle half of the days like [date], of work or off, or of all the user's days while there are few like it; null with too few
     * of them all. [minute] is counted from midnight; 1440 is the whole day.
     */
    public fun usual(minute: Int, date: LocalDate): TodayStory.Normal? {
        val slot = (minute / SLOT_MINUTES).coerceIn(0, SLOTS)
        val known = past.mapNotNull { day -> day.before(slot)?.let { day.kind to it.toDouble() } }
        if (known.size < MIN_DAYS) return null
        val kind = calendar.kind(date)
        val alike = known.alike(kind) { it.first }
        val sorted = (alike ?: known).map { it.second }.sorted()
        fun at(share: Double): Double {
            val place = share * (sorted.size - 1)
            val low = place.toInt()
            return sorted[low] + (place - low) * (sorted[minOf(low + 1, sorted.lastIndex)] - sorted[low])
        }
        return TodayStory.Normal(at(0.25), at(0.5), at(0.75), of = kind.takeIf { alike != null })
    }

    public companion object {
        public const val MIN_DAYS: Int = 10
        private const val SLOT_MINUTES = 10
        private const val SLOTS = 144

        /** With fewer steps in a whole day the band was most likely not worn. */
        private const val WORN_STEPS = 500

        /**
         * [totals] are each day's steps as its own page tells them. The band keeps only some days of minutes, so its
         * count of a day can come with a few of them: when the rest was walked isn't known, and such a day says nothing
         * of the hours. The [unusual] days, in epoch days, say nothing at all, see [PersonalRange.ordinaryDays].
         */
        public fun of(
            readings: List<DayRibbon.Reading>, zone: ZoneId, totals: Map<LocalDate, Int> = emptyMap(), unusual: Set<Long> = emptySet(),
            calendar: WorkCalendar = WorkCalendar(emptySet()),
        ): DayPace {
            val byDay = HashMap<LocalDate, IntArray>()
            readings.forEach { r ->
                val steps = r.steps?.takeIf { it > 0 } ?: return@forEach
                val at = Instant.ofEpochSecond(r.time).atZone(zone)
                val slots = byDay.getOrPut(at.toLocalDate()) { IntArray(SLOTS + 1) }
                slots[(at.hour * 60 + at.minute) / SLOT_MINUTES + 1] += steps
            }
            // Slot n holds everything walked before n × 10 minutes.
            byDay.values.forEach { for (i in 1..SLOTS) it[i] += it[i - 1] }
            val worn = (byDay.mapValues { it.value[SLOTS] } + totals).filterValues { it >= WORN_STEPS }
            val ordinary = PersonalRange.ordinaryDays(worn.keys.mapTo(HashSet()) { it.toEpochDay() }, unusual)
            val past = worn.filterKeys { it.toEpochDay() in ordinary }
                .map { (day, steps) -> Past(calendar.kind(day), steps, byDay[day]?.takeIf { it[SLOTS] * 5L >= steps * 4L }) }
            return DayPace(past, calendar)
        }
    }
}
