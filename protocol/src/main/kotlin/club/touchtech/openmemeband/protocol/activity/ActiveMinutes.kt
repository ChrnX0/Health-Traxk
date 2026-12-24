package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import kotlin.math.roundToInt

/** Minutes of activity in some stretch of time, split by how hard they were. */
public data class ActiveMinutes(public val moderate: Int, public val vigorous: Int) {
    public val total: Int get() = moderate + vigorous

    /**
     * What they are worth towards the week: a vigorous minute counts as two moderate ones, the rule of thumb of the
     * Physical Activity Guidelines for Americans (2nd edition, 2018, https://odphp.health.gov/paguidelines).
     */
    public val points: Int get() = moderate + 2 * vigorous

    public operator fun plus(other: ActiveMinutes): ActiveMinutes = ActiveMinutes(moderate + other.moderate, vigorous + other.vigorous)

    public companion object {
        public val NONE: ActiveMinutes = ActiveMinutes(0, 0)

        internal fun of(readings: Collection<ActivityIntensity.Reading>): ActiveMinutes {
            val vigorous = readings.count { it.level == ActivityIntensity.Level.VIGOROUS }
            return ActiveMinutes(readings.size - vigorous, vigorous)
        }
    }
}

/** One day's active minutes. */
public data class ActiveDay(
    public val date: LocalDate,
    /** Null when nothing was read that day: that is unknown, not a day without activity. */
    public val minutes: ActiveMinutes?,
    /** The part of them inside each recorded workout, by when it started. */
    public val workouts: Map<Long, ActiveMinutes>,
    /** How many were worked out from steps and heart rate, for want of the band's own measure. */
    public val estimated: Int,
    /** How much of the day was measured, 0–100. Today is held to the hours it has had so far, and has no share before the first is over or read. */
    public val coveragePercent: Int?,
    /** A strength workout was recorded, or its sets written down. */
    public val strength: Boolean,
) {
    /** What happened outside any workout: walking, stairs, housework. */
    public val elsewhere: ActiveMinutes?
        get() = minutes?.let { all -> workouts.values.fold(all) { left, w -> ActiveMinutes(left.moderate - w.moderate, left.vigorous - w.vigorous) } }

    public companion object {
        /** Hours with a reading that make a whole day, as [DayEffort.VALID_DAY_SECONDS]: nights on the charger take nothing away. */
        public const val WHOLE_DAY_HOURS: Int = DayEffort.VALID_DAY_SECONDS / 3600

        private const val MINUTE = 60L
        private const val HOUR = 3_600L

        /**
         * The day from [from] until [to], as known at [now]. [readings] come from [ActivityIntensity.levels] and
         * [worn] says when the band was on: any times with a heart rate or steps. Both may reach past the day.
         */
        public fun of(
            date: LocalDate, from: Long, to: Long, now: Long,
            readings: Map<Long, ActivityIntensity.Reading>, workouts: List<Span>, worn: List<Long>, strength: Boolean,
        ): ActiveDay {
            val inside = readings.filterKeys { it in from until to }
            val end = minOf(to, now)
            val hours = worn.filter { it in from until end }.map { (it - from) / HOUR }.toSet()
            // The hour under way isn't missing before its first reading.
            val over = maxOf(end - from, 0) / HOUR
            val due = if (over in hours) over + 1 else over
            val byWorkout = inside.entries.groupBy({ (time, _) -> workouts.firstOrNull { time < it.end && time + MINUTE > it.start }?.start }, { it.value })
            return ActiveDay(
                date = date,
                minutes = if (hours.isEmpty() && inside.isEmpty()) null else ActiveMinutes.of(inside.values),
                workouts = byWorkout.entries.mapNotNull { (start, some) -> start?.let { it to ActiveMinutes.of(some) } }.toMap(),
                estimated = inside.values.count { it.estimated },
                coveragePercent = if (due == 0L) null else (hours.size * 100 / minOf(due.toInt(), WHOLE_DAY_HOURS)).coerceAtMost(100),
                strength = strength,
            )
        }
    }
}

/**
 * A calendar week against what the World Health Organization recommends for adults (2020 guidelines,
 * https://www.ncbi.nlm.nih.gov/books/NBK566046/): 150 to 300 moderate minutes, or 75 to 150 vigorous ones, or a mix,
 * and strength on two days. Any minute counts, however short the stretch; more than that brings more.
 */
public data class ActiveWeek(public val days: List<ActiveDay>, public val today: LocalDate) {
    public enum class Standing { BELOW, WITHIN, ABOVE }

    /** What a week is worth on average, and how many weeks say so. */
    public data class Usual(public val points: Int, public val weeks: Int)

    /** The days that have begun. */
    public val past: List<ActiveDay> get() = days.filter { !it.date.isAfter(today) }

    public val minutes: ActiveMinutes get() = past.mapNotNull { it.minutes }.fold(ActiveMinutes.NONE, ActiveMinutes::plus)
    public val points: Int get() = minutes.points

    /** What each recorded workout brought, by when it started. One that crosses midnight is added up from both days. */
    public val workouts: Map<Long, ActiveMinutes>
        get() = past.flatMap { it.workouts.entries }.groupingBy { it.key }.fold(ActiveMinutes.NONE) { sum, part -> sum + part.value }

    public val elsewhere: ActiveMinutes get() = past.mapNotNull { it.elsewhere }.fold(ActiveMinutes.NONE, ActiveMinutes::plus)

    /** How many of [minutes] were worked out from steps and heart rate. */
    public val estimated: Int get() = past.sumOf { it.estimated }

    /** Moderate minutes short of [MINIMUM]. */
    public val left: Int get() = (MINIMUM - points).coerceAtLeast(0)

    /** Moderate minutes a day, today's among them, that reach [MINIMUM] by the end of the week. Null once there or once the week is over. */
    public val perDay: Int? get() {
        val remaining = days.count { !it.date.isBefore(today) }
        return if (left == 0 || remaining == 0) null else (left + remaining - 1) / remaining
    }

    public val standing: Standing get() = when {
        points < MINIMUM -> Standing.BELOW
        points <= RANGE_END -> Standing.WITHIN
        else -> Standing.ABOVE
    }

    /** Days that are over and that nobody measured. With any, the week had at least [minutes]. */
    public val unread: Int get() = past.count { it.minutes == null && it.date != today }

    public val strengthDays: Int get() = past.count { it.strength }

    public val quality: MetricQuality get() {
        val shares = past.mapNotNull { it.coveragePercent }
        return MetricQuality.of(if (shares.isEmpty()) 0 else shares.sum() / shares.size, past.count { it.minutes != null })
    }

    /** Measured well enough to be held against other weeks. */
    private val comparable: Boolean get() = quality.grade <= MetricQuality.Grade.FAIR

    public companion object {
        public const val MINIMUM: Int = 150
        public const val RANGE_END: Int = 300
        public const val STRENGTH_DAYS: Int = 2

        /** Weeks the usual one is made from, and how many it can't do without. Both are this app's choice. */
        public const val USUAL_WEEKS: Int = 4
        public const val MIN_USUAL_WEEKS: Int = 2

        /** What a week is usually worth, from the last [USUAL_WEEKS] of [before] (oldest first) that were measured well enough. */
        public fun usual(before: List<ActiveWeek>): Usual? = before.filter { it.comparable }.takeLast(USUAL_WEEKS)
            .takeIf { it.size >= MIN_USUAL_WEEKS }?.let { some -> Usual(some.map { it.points }.average().roundToInt(), some.size) }

        /** What the weeks among [weeks] that are over were worth on average: the one under way would pull it down. */
        public fun average(weeks: List<ActiveWeek>): Int? =
            weeks.filter { it.comparable && it.days.last().date < it.today }.takeIf { it.isNotEmpty() }?.map { it.points }?.average()?.roundToInt()
    }
}
