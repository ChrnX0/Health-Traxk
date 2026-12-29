package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.overview.Overview
import java.time.LocalDateTime

/**
 * The user's history, as [Answers] asks for it. Whoever has it only reads: what a number means, which days count and how they are held together is decided
 * there. Days are counted since 1970, and what was measured asleep belongs to the day the night ended on. What isn't known is missing, and never guessed.
 */
public interface AskData {
    public val now: AskNow

    /** Days that the user told not to be ordinary. They don't say what is usual. */
    public val unusual: Set<Long> get() = emptySet()

    /** Which days are worked. Without it every day is alike. */
    public val calendar: WorkCalendar? get() = null

    /** The first day that anything is known of: before it, a day without a workout or an alert only wasn't told of. */
    public val begun: Long?

    /** Whoever tells the number that goes by [key]. */
    public fun sources(key: String): List<Source>

    /** That number as [app] tells it, from [first] or from the first there is to [last]: one for each day that has it, oldest first. */
    public fun days(key: String, app: String?, first: Long?, last: Long): List<Reading>

    /** Every blood pressure that [app] tells of, oldest first, from the day [first] or from the first there is to the day [last]. */
    public fun pressures(app: String?, first: Long?, last: Long): List<HomePressure.Reading>

    /** All there are, oldest first. */
    public val workouts: List<Workout>

    /** What the user said to have been so (true) or not (false) of a day, by the day after it: the diary asks in the morning. */
    public val tags: Map<Long, Map<String, Boolean>>

    /** What the user wants to reach in a day, by the key of its number and in its unit. */
    public val goals: Map<String, Double>
    public val need: SleepNeed? get() = null

    /** The four weeks up to today, as the page of the whole health tells them. */
    public val overview: Overview? get() = null

    /** What goes along with each thing known of a day, as the page of the discoveries tells it. */
    public val habits: Map<String, Habits.Found> get() = emptyMap()

    /**
     * What was usual on each day from [first] to [last], and where that day lies, for a number that is read all day long and moves with the hours it was read in:
     * the stress and the pulse. The days of all others say it by themselves.
     */
    public fun normals(key: String, first: Long, last: Long): Map<Long, Normal>? = null

    /** Workouts that the user took out of the records, by when they began: one that was left running, or one measured wrong. */
    public val leftOut: Set<Long> get() = emptySet()

    /** In how many seconds each workout, by when it began, went the fastest [distance] in it. Those that are [leftOut] aren't among them. */
    public fun bestTimes(distance: BestTimes.Distance): Map<Long, Int> = emptyMap()

    /** Another app, or null for this app's own devices, that tells a number on so many [days] since the day [first]. */
    public data class Source(val app: String?, val first: Long, val days: Int)

    /** A workout with the numbers that its own page shows. What nobody measured, or what says nothing about its sport, is null. */
    public data class Workout(
        /** Unix seconds, by which it is told from all others. */
        val start: Long,
        /** By the clock of the place it was in. */
        val at: LocalDateTime,
        /** One of the keys of [AskNames.sports]. */
        val sport: String,
        /** The families of [Sports] that it belongs to. */
        val families: Set<String> = emptySet(),
        val seconds: Int,
        val metres: Double? = null,
        val kcal: Double? = null,
        val heart: Double? = null,
        val peak: Double? = null,
        /** Only where nothing but the body climbs. */
        val climb: Double? = null,
        val load: Double? = null,
        /** Seconds for each kilometre, of a sport that goes some way. */
        val pace: Double? = null,
        /** Whether it is gone on foot: nobody goes as fast there as on wheels. */
        val onFoot: Boolean = false,
    ) {
        val day: Long get() = at.toLocalDate().toEpochDay()

        /** Whether it is what somebody means by [name], the key of a sport or of a family. */
        public fun isOf(name: String?): Boolean = name == null || name == sport || name in families
    }
}
