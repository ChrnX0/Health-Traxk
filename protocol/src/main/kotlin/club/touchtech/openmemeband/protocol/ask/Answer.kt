package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Standing
import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * What the user's history says to a [Question]: numbers, and the days they stand on. It has no words, for those are the page's. Days are counted since 1970,
 * and a night goes by the one it ended on.
 */
public data class Answer(
    /** As it was answered: what its words left open is filled in. */
    val question: Question,
    val said: Said,
    /** What it stands on. Null where that is told by its parts, or where there is nothing. */
    val basis: Basis? = null,
    /** What it looked at, oldest first: a day, a week or a month for each. */
    val points: List<ExternalDays.Point> = emptyList(),
    /** The workouts it is about, by when they began in Unix seconds, newest first. */
    val workouts: List<Long> = emptyList(),
    /** Whether it is so, where somebody wants to know that. */
    val check: Check? = null,
)

/** Whether it is as somebody asked. */
public data class Check(
    /** By what is known. Null where that isn't enough to tell. */
    val so: Boolean?,
    /** Whether today may still change it. */
    val open: Boolean = false,
    /** As [Said.Count.limit]. */
    val limit: Limit.Value? = null,
    /** On how many days, or weeks, or in how many workouts it was so by itself, and of how many, where [so] says it of their average. */
    val alone: Pair<Int, Int>? = null,
)

/** So much of what a question is about, in the unit of that. [lower] is the lower one of a blood pressure. */
public data class Amount(val value: Double, val lower: Double? = null)

/** The days from [first] to [last], and how much is known of them. */
public data class Basis(
    val first: Long,
    val last: Long,
    /** On how many of them it is known. For workouts, how many there were. */
    val known: Int,
    /** How many there were that it could be known of. */
    val wanted: Int,
    /** By how many days each app told of it, null being this app's own devices. */
    val sources: Map<String?, Int> = emptyMap(),
    /** Whether they were asked for from before anything was known: then [first] is where that begins. */
    val cut: Boolean = false,
    /** Whether today is one of them, which isn't over: it may still bring more. */
    val open: Boolean = false,
)

/** What is usual for the user. */
public data class Normal(
    /** Between these lie about nine in ten of the days or, where [middle] is there, half of them on each side of it. */
    val low: Amount?,
    val high: Amount?,
    val middle: Double? = null,
    /** On a day of work, or off, where those are told apart. */
    val of: DayKind? = null,
    /** Where what was asked about lies. */
    val place: PersonalRange.Position? = null,
    /** Whether it is what is usual for the average of so many days, which moves less than one day. */
    val average: Boolean = false,
    /** Whether the range is too wide to tell anything: then there is no [place] in it. */
    val wide: Boolean = false,
)

/** One of two times, groups or sports that are held against each other. */
public data class Side(
    /** What one day, or one workout, has on average. Null where nothing is known of it, and where it is the number of workouts that counts. */
    val amount: Amount?,
    /** What they have together, of what adds up. */
    val total: Double? = null,
    /** How many days, or workouts, it is of. */
    val known: Int,
    val basis: Basis? = null,
    val sport: String? = null,
    /** How many minutes the workouts of the [sport] took together. */
    val minutes: Double? = null,
    /** What an hour of it has, for the energy of a sport: some workouts are only longer. */
    val hourly: Double? = null,
)

/** One line of a list. What it stands for is the one that isn't null, or the days from [first] to [last]. */
public data class Row(
    val first: Long? = null,
    val last: Long? = null,
    /** For a night, the day whose evening it began on. */
    val weekday: DayOfWeek? = null,
    val sport: String? = null,
    val part: HomePressure.Part? = null,
    /** When it began, in Unix seconds. */
    val workout: Long? = null,
    val amount: Amount,
    /** What [amount] adds up to, where that is an average, or the average where it is what adds up. For how many workouts there were, the minutes they took. */
    val also: Double? = null,
    /** How many days, or workouts, are in it. */
    val known: Int = 1,
    /** As [Side.hourly]. */
    val hourly: Double? = null,
    /** At what minute of the day the workouts of a [part] usually begin. */
    val clock: Int? = null,
)

/** A goal of a day, by the key of its number, or an amount that somebody named. That of how many workouts there were is `workouts`. */
public data class GoalDay(val key: String, val goal: Double, val has: Double?) {
    val met: Boolean get() = has != null && has >= goal
    val left: Double get() = (goal - (has ?: 0.0)).coerceAtLeast(0.0)
}

public sealed interface Said {
    /** One number. */
    public data class One(
        val how: How,
        val amount: Amount,
        /** The day it is of, where it is of one alone. It may be one before the day that was asked about: a body weighs on it what it did the last time. */
        val day: Long? = null,
        /** When it was measured, where that is known, by the clock of the place. */
        val at: LocalDateTime? = null,
        /** The average of what [amount] adds up, or what adds up to an average. */
        val also: Double? = null,
        /** How much of it is of the last four weeks, where it is of a longer time. */
        val lately: Double? = null,
        /** Which part it is of the time asleep or, for the time awake, of that and it. */
        val share: Double? = null,
        val normal: Normal? = null,
        /** Against the time before. */
        val moved: Moved? = null,
        /** Against what is published for everybody. */
        val standing: Standing? = null,
        /** As [Side.hourly]. */
        val hourly: Double? = null,
        /** How many readings the pressure of a day is of. */
        val times: Int? = null,
    ) : Said

    public enum class How {
        DAY, AVERAGE, TOTAL, MEDIAN,

        /** The last one there is of what isn't measured every day. */
        LATEST,

        /** How many there were. */
        COUNT,

        /** The highest there was. */
        HIGHEST,
    }

    /** By how much an average is more than that of the days of [than], or else of the four weeks before, and whether it is more than such days differ anyway. */
    public data class Moved(val by: Amount, val answer: Habits.Answer, val than: Span? = null)

    /** What is usual, for each kind of day that is told apart. [asked] is what somebody wants to know the place of. */
    public data class Normals(val normals: List<Normal>, val asked: Amount? = null, val standing: Standing? = null) : Said

    /** Between which numbers nine in ten days lie, and the two ends. */
    public data class Spread(val low: Double, val high: Double, val least: Row, val most: Row) : Said

    /** So many workouts, and what they come to together. */
    public data class Trained(
        val count: Int,
        val minutes: Double,
        val metres: Double?,
        val kcal: Double?,
        /** How many of them are of the last four weeks, where they are of a longer time. */
        val lately: Int? = null,
    ) : Said

    /** Two sides, how much more [one] has than [other], and what that is worth. */
    public data class Two(
        val one: Side, val other: Side, val by: Amount?,
        /** Whether it is more than such days differ from each other anyway. Null where that can't be asked: a day against a day, a sport against a sport. */
        val answer: Habits.Answer? = null,
        /** Whether [other] is what the days of [one] would be by those around them that are like them in everything else, and no plain average. */
        val matched: Boolean = false,
        /** Whether the two were measured by different devices, which alone can make a difference. */
        val apart: Boolean = false,
        /** What the last four weeks did, where the two are further from each other. */
        val lately: Moved? = null,
        /** Whether [by] lies between what each side has together, and not between their averages. */
        val sums: Boolean = false,
        /** Every part of the day by itself, where [one] is one of them and [other] all the others. */
        val parts: List<Row> = emptyList(),
    ) : Said

    /** In the order they were asked for: the best first, or the oldest. */
    public data class Rows(
        val rows: List<Row>,
        /** Those of the other end, where neither is the better one. */
        val ends: List<Row> = emptyList(),
        /** How many there are in all. */
        val of: Int = rows.size,
        /** So many metres within each workout, wherever in it they were gone the fastest. Null where the rows are of whole ones. */
        val metres: Double? = null,
        /** The best there had been before the time that was asked about, where that was for its records. */
        val former: Row? = null,
        /** Whether the first of [rows] is better than [former], as the pages write both. */
        val record: Boolean = false,
    ) : Said

    /** On [days] of [of] days it was so. Where somebody asks for weeks, months or years, all of it is about these. */
    public data class Count(
        val days: Int, val of: Int,
        /** Of how many more nobody can tell. */
        val untold: Int = 0,
        /** Whether today, or the week it is in, may still be one more. It isn't among [of]. */
        val open: Boolean = false,
        /** The same of the last four weeks, or of the last twelve weeks or months. */
        val lately: Pair<Int, Int>? = null,
        /** Which ones, newest first. */
        val list: List<Row> = emptyList(),
        /** Which ones were not, where somebody wants to know whether all of them were. */
        val missed: List<Row> = emptyList(),
        /** What the limit was, where the question had only a word for it: something published for everybody, or a goal. Null where it goes by what was usual on each day. */
        val limit: Limit.Value? = null,
        /** The one that came the closest, where none was so. */
        val closest: Row? = null,
        /** How many readings there were on these days together, where a day may have several. */
        val times: Int? = null,
    ) : Said

    /** The last day it was so, or the first, and how many days [ago]. Null where there was none. [metres] is as in [Rows], and [closest] as in [Count]. */
    public data class When(val row: Row?, val ago: Long?, val limit: Limit.Value? = null, val metres: Double? = null, val closest: Row? = null) : Said

    /** How many days in a row it is so, and how many it was at most. As in [Count] it may be about weeks. */
    public data class Streak(
        val now: Row?, val longest: Row?, val limit: Limit.Value? = null,
        /** The last ones in a row, where it isn't so any more. */
        val last: Row? = null,
        /** Whether of the day after [last] only nothing is known. */
        val lost: Boolean = false,
        /** What would be the longest if each single day that nobody knows of, between two that were so, had been so too. Null where that makes no difference. */
        val maybe: Row? = null,
    ) : Said
    public data class Goals(val goals: List<GoalDay>, val days: Int = 1) : Said

    /** What there is on the way to a goal, up to [day]. [by] is how much more it takes, or less where that is below 0: a weight may have to go down. */
    public data class Left(val goal: GoalDay, val day: Long, val by: Double = goal.left) : Said
    public data class Need(val need: SleepNeed, val lately: Double?) : Said
    public data class Together(val result: TwoMeasures.Result) : Said

    /** What goes along with it, the furthest first, and how many others don't, or can't be told yet. */
    public data class Causes(val causes: List<Cause>, val alike: List<Which>, val untold: Int, val day: One? = null) : Said

    /** [by] is how much more there is with it. [then] tells whether it was so before the day that was asked about. */
    public data class Cause(val which: Which, val with: Double, val without: Double, val days: Int, val then: Boolean? = null) {
        val by: Double get() = with - without
    }

    /** Several numbers at once. */
    public data class Report(val numbers: List<Answer>) : Said

    /** The four weeks up to today, as the page of the whole health tells them. */
    public data class Health(val overview: Overview) : Said

    /** Nothing to answer with. */
    public data class Nothing(
        val why: Why,
        /**
         * The last day it is known on up to the time that was asked about or, without any, the last one of all. Of workouts it is the last one that was as
         * somebody asked, or else the last one of the sport.
         */
        val newest: Row? = null,
        val has: Int = 0,
        val needs: Int = 0,
        /** How many days there are of the others, where [has] are those that are held against them. */
        val others: Int? = null,
        /** As in [Count]. */
        val closest: Row? = null,
    ) : Said {
        public enum class Why {
            /** It was never measured. */
            NEVER,

            /** Not in the time that was asked about. */
            NOT_THEN,

            /** The time is known, and there was none in it. */
            NONE,

            /** On too few days, [has] of the [needs] it takes. */
            TOO_FEW,

            /** The user has no such goal. */
            NO_GOAL,

            /** It has no such thing: nobody tells the distance of a yoga class. */
            NOT_OF_IT,
        }
    }
}
