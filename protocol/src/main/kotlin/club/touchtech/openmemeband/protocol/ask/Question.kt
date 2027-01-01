package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * What somebody asked of their own history, read out of their words by [QuestionReader]. It says what is wanted and of which days, and nothing of how to say
 * the answer. Where the words left something open it is null, and who answers decides, and shows what it decided.
 *
 * What was decided where the language leaves a doubt: docs/perguntar-ao-historico.md.
 */
public data class Question(
    val about: About,
    val want: Want,
    /** What is ranked, or told one by one. */
    val by: Grain? = null,
    /** How many of the best, or of the worst. */
    val top: Int = 1,
    val span: Span? = null,
    /** What [span] is held against. */
    val than: Span? = null,
    /** Only days like these count. */
    val only: List<Which> = emptyList(),
    /** Days like these are held against the others. */
    val beside: Which? = null,
    val limit: Limit? = null,
    /** What may go along with [about], or is held against it: one sport against another. */
    val other: About? = null,
    /**
     * What the answer itself is held against, where somebody only wants to know whether it was so much: "treinei 3 vezes essa semana?", "corri 50 km em
     * novembro?". A [limit] is what each day, or each workout, has to be.
     */
    val check: Limit.Value? = null,
    /** Whether somebody wants to know if it was so on all of them: "treinei todos os dias essa semana?". */
    val every: Boolean = false,
)

/** What a question is about. */
public sealed interface About {
    /** A number of a day, by its key in [club.touchtech.openmemeband.protocol.overview.HealthNumbers] or in [AskNumbers]. */
    public data class Number(val key: String) : About

    /** The workouts of a [sport], by a name of [Sports] or by the key it has in [AskNames], or all of them, and the [figure] that is asked of them. */
    public data class Workouts(val sport: String? = null, val figure: Figure? = null) : About

    /** What was noted of a day, or of the one before a night, by its key; or that it was noted not to be [there]. */
    public data class Tag(val key: String, val there: Boolean = true) : About

    /** All the goals the user has. */
    public data object Goals : About

    /** The health as a whole. */
    public data object Everything : About
}

/** Families of sports that people ask for by one word, whichever of the many of the band it was. */
public object Sports {
    public const val RUN: String = "run"
    public const val WALK: String = "walk"
    public const val TREADMILL: String = "treadmill"
    public const val TRAIL_RUN: String = "trail_run"
    public const val RIDE: String = "ride"
    public const val INDOOR_RIDE: String = "indoor_ride"
    public const val SWIM: String = "swim"
    public const val HIKE: String = "hike"
    public const val STRENGTH: String = "strength"
    public const val FOOTBALL: String = "football"
    public const val YOGA: String = "yoga"

    /** Those that go some way, so that one can be faster at them. */
    internal val PACED: Set<String> = setOf(RUN, WALK, TREADMILL, TRAIL_RUN, RIDE, INDOOR_RIDE, SWIM, HIKE)
}

/** What a workout has. */
public enum class Figure {
    TIME, DISTANCE,

    /** The distance where the sport has one, or else the time: what makes one the longest. */
    LENGTH,
    ENERGY,

    /** Less time for as much way is the better one. */
    PACE,

    /** The average beat, and the highest there was. */
    HEART, PEAK,
    CLIMB,

    /** How hard it was. */
    LOAD,
}

public enum class Want {
    /** How much there was: the total of what adds up, or else the average, or the last one there is. */
    AMOUNT, AVERAGE, TOTAL, MEDIAN,

    /** How far apart the days lie. */
    SPREAD,

    /** How it stands: against the user's own usual, against the weeks before, and against what is published for everybody, where something is. */
    HOW,

    /** What is usual for the user. */
    USUAL,

    /** How much would be enough. */
    NEED,

    /** How much is missing to the goal. */
    LEFT,

    /** Whether it has been changing. */
    TREND,

    /** By how much it changed over a time. */
    CHANGE,

    /** One time against another, or one sport. */
    AGAINST,

    MOST, LEAST,

    /** By what is good of the number. */
    BEST, WORST,

    /** On how many days. */
    DAYS,

    /** When it was so for the last time, or for the first. */
    LAST, FIRST,

    /** How many days in a row. */
    RUN,

    /** Each day, week or month. */
    EACH,

    /** Some days against the others. */
    GROUPS,

    /** Two numbers side by side. */
    TOGETHER,

    /** What goes along with it. */
    CAUSES,
}

public enum class Grain {
    DAY, WEEK, MONTH, YEAR, WEEKDAY, WORKOUT,

    /** Each kind of workout, all of them together. */
    SPORT,
}

/** From [first] to [last], both included. Without a [first] it is all there is up to then. For what is measured asleep a day is the one the night ended on. */
public data class Span(val first: LocalDate?, val last: LocalDate) {
    init {
        require(first == null || first <= last) { "A time that ends before it starts" }
    }
}

/** Days that are alike in something. */
public sealed interface Which {
    /** For a night, the day it ended on where [days] are the weekend or the rest of the week, and otherwise the one it began on. */
    public data class Weekdays(val days: Set<DayOfWeek>) : Which {
        val weekend: Boolean get() = days == WEEKEND
        val week: Boolean get() = days == WEEK
    }

    public data class Kind(val kind: DayKind) : Which
    public data object Holiday : Which

    /** With something noted, or noted not to have been [there]. */
    public data class Tag(val key: String, val there: Boolean = true) : Which
    public data class Workouts(val sport: String? = null, val there: Boolean = true) : Which

    /** Only what was measured, or began, in this part of the day. */
    public data class Part(val part: HomePressure.Part) : Which
    public data class Number(val key: String, val limit: Limit) : Which

    public companion object {
        public val WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        public val WEEK: Set<DayOfWeek> = DayOfWeek.entries.toSet() - WEEKEND
    }
}

/** What a day has to be to count. */
public sealed interface Limit {
    /**
     * In the number's own unit; a time of the day in minutes after midnight. [to] is the other end of what lies between two, [lower] and [lowerTo] are the same of
     * the lower of two pressures, and [figure] is what of a workout is meant.
     */
    public data class Value(val than: Than, val value: Double, val to: Double? = null, val lower: Double? = null, val lowerTo: Double? = null, val figure: Figure? = null) : Limit

    public enum class Than { MORE, AT_LEAST, LESS, AT_MOST, BETWEEN }

    /** What only the user's own days, or their goals, can turn into a number. */
    public enum class Word : Limit { HIGH, LOW, GOOD, BAD, GOAL, NO_GOAL }
}

/** What came out of reading a question. */
public sealed interface Understood {
    /** What was typed that no rule could use. An answer that leaves it out has to say so. */
    public val unknown: List<String>

    /** What was read as another word, which is said too: the first is as it was typed. */
    public val fixed: List<Pair<String, String>>

    /** All that was asked at once, in the order it was: "passos e calorias de hoje" are two [questions]. */
    public class Asked internal constructor(
        public val questions: List<Question>,
        override val unknown: List<String>,
        override val fixed: List<Pair<String, String>>,
        /** The words it was read from, which the next question can go on from. */
        internal val words: List<Chunk>,
        /** What it holds against each other. */
        internal val rivals: Rivals? = null,
    ) : Understood

    /** Nothing that this app can answer, and [why]. [about] is what it does have on the subject. */
    public data class Refused(val why: Why, val about: About? = null, override val unknown: List<String> = emptyList(), override val fixed: List<Pair<String, String>> = emptyList()) :
        Understood

    public enum class Why {
        /** Whether somebody has an illness. */
        DIAGNOSIS,

        /** What somebody should take, or whether to see a doctor. */
        ADVICE,

        /** What to do, with no number named: not a sum, so the app answers with what its notes of the day rest on. */
        WHAT_TO_DO,

        /** What hasn't happened yet. */
        FUTURE,

        /** At what time of the day something is, where only its days are kept side by side. */
        HOUR,

        /** Nothing in it is something the app keeps. */
        NOTHING,
    }
}

/** Whether its days are nights, so that "6 of them" are six nights. */
public val About.countsNights: Boolean get() = this is About.Number && AskNumbers[key].days == AskNumbers.Days.NIGHT
