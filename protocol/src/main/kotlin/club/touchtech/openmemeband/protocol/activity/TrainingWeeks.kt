package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * The training of each week: how long it was, how hard on the heart, and in which heart-rate zones its time went.
 *
 * The effort is the one of [DayEffort], Edwards' summed zones, counted over the workouts alone. In 15 well-trained cyclists it went along with how
 * their fitness changed in ten weeks, though less closely than points made from each one's own blood lactate (Sanders et al. 2017,
 * https://doi.org/10.1123/ijspp.2016-0454). No share of the zones is told as the right one, and no week is told as too much.
 */
public object TrainingWeeks {
    /** What the heart rate of a workout gave: the seconds in each zone, zone 1 first, and for how many of its seconds there was a heart rate at all. */
    public data class Heart(val zoneSeconds: List<Int>, val read: Int)

    /** A workout by its [id], which lasted [seconds]. */
    public data class Workout(val id: Long, val seconds: Int, val heart: Heart?) {
        /** In points, or null without a heart rate. When that is missing for a part of it, the effort was at least this. */
        val effort: Int? get() = heart?.let { DayEffort.points(it.zoneSeconds) }

        private val unread: Int get() = (seconds - (heart?.read ?: 0)).coerceAtLeast(0)

        /** Whether enough of it has a heart rate for the effort to be close to what it was. */
        val whole: Boolean get() = unread <= seconds * MISSING

        /** How much of it has a heart rate, rounded down. */
        val readPercent: Int get() = percentRead(unread, seconds)
    }

    public data class Week(val window: TrendWindow, val totals: WorkoutLog.Totals, val workouts: List<Workout>) {
        /** Seconds in each zone, zone 1 first. */
        val zoneSeconds: List<Int> = List(ZONES) { i -> workouts.sumOf { it.heart?.zoneSeconds?.getOrNull(i) ?: 0 } }

        /** Seconds with a heart rate, lower than the first zone. */
        val below: Int = workouts.sumOf { w -> w.heart?.let { it.read - it.zoneSeconds.sum() }?.coerceAtLeast(0) ?: 0 }

        /** Seconds of training without a heart rate. */
        val unread: Int = workouts.sumOf { w -> (w.seconds - (w.heart?.read ?: 0)).coerceAtLeast(0) }

        /** Whether the heart rate of enough of it is known for the week to be held against others. */
        val whole: Boolean = unread <= totals.seconds * MISSING

        /** How much of its training has a heart rate, rounded down. */
        val readPercent: Int get() = percentRead(unread, totals.seconds)

        /** What its workouts add up to, each in the points that its own page tells; null when none of them has a heart rate. Unless [whole], it was more. */
        val effort: Int? = if (workouts.isEmpty()) 0 else workouts.mapNotNull { it.effort }.takeIf { it.isNotEmpty() }?.sum()
    }

    /** What a week is looked at by, in the whole numbers that a screen shows. */
    public enum class Measure {
        /** Points. */
        EFFORT,
        MINUTES,

        /** Minutes in the two highest zones. */
        HARD_MINUTES;

        /** Null when nobody knows. */
        public fun of(week: Week): Int? = when (this) {
            EFFORT -> week.effort
            MINUTES -> week.totals.seconds / 60
            HARD_MINUTES -> if (week.effort == null) null else hardMinutes(week.zoneSeconds)
        }

        public fun of(workout: Workout): Int? = when (this) {
            EFFORT -> workout.effort
            MINUTES -> workout.seconds / 60
            HARD_MINUTES -> workout.heart?.let { hardMinutes(it.zoneSeconds) }
        }
    }

    public enum class Position { BELOW, WITHIN, ABOVE }

    /** Where about nine in ten weeks fall, or how many weeks are [missing] to say it. */
    public data class Usual(val range: IntRange?, val missing: Int)

    /** The last [count] calendar weeks, oldest first and the one holding [today] last. [hearts] has the heart rate of a workout by its id. */
    public fun of(entries: List<WorkoutLog.Entry>, hearts: Map<Long, Heart>, today: LocalDate, firstDay: DayOfWeek, count: Int): List<Week> =
        WorkoutLog.weeks(entries, today, firstDay, count).map { w ->
            Week(w.window, w.totals, entries.filter { it.date in w.window.start..w.window.end }.map { Workout(it.id, it.seconds, hearts[it.id]) })
        }

    /**
     * What was usual when the week [at] this place of [weeks] began, by the same rule as a night ([PersonalRange]) over the weeks before it. Those before
     * the [first] workout of all don't count, nor those of which most days are among the [unusual] ones, nor, unless it is only about the time, those
     * without a good part of the heart rate.
     */
    public fun usual(weeks: List<Week>, at: Int, measure: Measure, first: LocalDate?, unusual: Set<Long>): Usual {
        val before = weeks.take(at).filter { first != null && it.window.end >= first }
        val ordinary = PersonalRange.ordinaryDays(before.flatMap { it.days() }.toSet(), unusual)
        val values = before.filter { w -> w.days().let { days -> 2 * days.count { it in ordinary } > days.size } }
            .filter { measure == Measure.MINUTES || it.whole }.mapNotNull(measure::of)
        return Usual(PersonalRange.wholeOf(values), (PersonalRange.MIN_NIGHTS - values.size).coerceAtLeast(0))
    }

    /** Where [week] is against the [usual]. While it is [running], or part of its heart rate is missing, it can only be said to be above. */
    public fun position(week: Week, running: Boolean, measure: Measure, usual: IntRange): Position? {
        val value = measure.of(week) ?: return null
        val open = running || (measure != Measure.MINUTES && !week.whole)
        return when {
            value > usual.last -> Position.ABOVE
            open -> null
            value < usual.first -> Position.BELOW
            else -> Position.WITHIN
        }
    }

    private fun Week.days(): List<Long> = window.days.map { it.toEpochDay() }

    private fun hardMinutes(zoneSeconds: List<Int>): Int = zoneSeconds.takeLast(2).sum() / 60

    private fun percentRead(unread: Int, of: Int): Int = if (of <= 0) 100 else (100L * (of - unread) / of).toInt()

    private const val ZONES = 5

    /** A tenth of a week's training without a heart rate still leaves its effort close to what it was. The app's choice. */
    private const val MISSING = 0.1
}
