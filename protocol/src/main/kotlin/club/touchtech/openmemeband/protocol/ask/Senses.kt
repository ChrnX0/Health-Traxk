package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.HomePressure
import java.time.LocalDate

/** What some words in a row can mean. The same words often have more than one, and what is around them tells which. */
internal sealed interface Sense {
    /** A number of a day, by its key. */
    data class Thing(val key: String) : Sense

    /** Something somebody does. Without a [tense] it is spoken of as such: "correr". */
    data class Act(val verb: Verb, val tense: Tense?) : Sense

    /** Workouts, of one sport or of any. */
    data class Sport(val name: String?) : Sense

    /** Something that can be noted of a day, or that it was not [there]: "em casa" is no travelling. */
    data class Tag(val key: String, val there: Boolean = true) : Sense

    /** What of a workout, or of a sleep. */
    data class Fig(val figure: Figure) : Sense

    /** What something is counted in, or what is looked for: "em que dia". Of [many] of them somebody asks how many there are, or how they are. */
    data class Of(val unit: Measure, val many: Boolean = false) : Sense

    /** A number with or without a unit; [lower] where there are two, as in a pressure. With a "+" after it it means that many [orMore]. */
    data class Value(val value: Double, val unit: Measure? = null, val lower: Double? = null, val orMore: Boolean = false) : Sense

    /** A time of the day, in minutes after midnight. Unless it is [sure], a 10 can also be ten in the evening. */
    data class Clock(val minute: Int, val sure: Boolean) : Sense

    data class Compare(val than: Limit.Than) : Sense

    /** From one [Value] or [Clock] to another. */
    data class Between(val from: Sense, val to: Sense) : Sense

    /** After or before a time of the day. */
    data class Side(val after: Boolean) : Sense

    /** Some days in a row. */
    data class Time(val period: Period) : Sense

    /** Beside [Cue.BY_DAY] or [Cue.AT_NIGHT], which part of the day it is. */
    data class At(val part: HomePressure.Part) : Sense

    /** As long as this, whichever days they are: "em um mês". Up to today where nothing else says which. */
    data class Within(val period: Period) : Sense

    /** The same days one [grain] before, of whatever time was spoken of, "o mesmo período do ano passado", or the [whole] of what they are part of: "o mesmo mês". */
    data class SameTime(val grain: Grain, val whole: Boolean = false) : Sense

    /** Its [place] among others: "a segunda melhor". */
    data class Nth(val place: Int) : Sense

    /** Days of a kind. [last] is the last of them, which the same words mean when one tells what was. */
    data class Days(val which: Which, val last: Period? = null) : Sense

    data class Per(val grain: Grain, val each: Boolean = false) : Sense

    /** An illness by its name, and the number that this app has on the subject. [measured] is whether that number is what doctors follow it by. */
    data class Illness(val about: String?, val measured: Boolean = false) : Sense
    data class No(val why: Understood.Why) : Sense

    /** Beside what the words say, that they speak of what was or of what is usual: "passei de 10 mil". */
    data class Told(val tense: Tense?) : Sense

    /** Words that change nothing of the answer, but for whether they speak of what was or of what is usual. */
    data class Filler(val tense: Tense? = null) : Sense
}

/** Words that say what is wanted, or that hold two parts of a question together. */
internal enum class Cue : Sense {
    HOW_MUCH, WHAT, WHEN, WHAT_TIME, HOW, WHY, HOW_LONG_AGO, HOW_OFTEN,

    /** Beside [WHAT] where the words can ask for what does something, and not only which one of some: "o que". */
    WHAT_DOES,

    MORE, LESS, BETTER, WORSE, GREATEST, SMALLEST, LATER, EARLIER, LONGEST, SHORTEST, FASTEST, SLOWEST, RECORD,

    /** Beside one of those above where it is said of the first of all, "the best", and never of one of two, "better". */
    OF_ALL,

    /** Beside one of those above where it speaks of how much a workout takes. */
    HARD,

    AVERAGE, TOTAL, MEDIAN, SPREAD, SHARE,

    UP, DOWN, IMPROVES, WORSENS, CHANGES, TREND,

    /** Against another time: "do que", "comparado com". */
    THAN, COMPARE, OR, AND, NOT,

    /** Beside [THAN] where it can also stand between two things: "passos x sono". */
    VERSUS,

    /** The one before, of whatever was spoken of: "do que na passada". */
    THE_ONE_BEFORE,

    /** "Do que antes". */
    THAN_BEFORE,

    /** "O que devo fazer?", "me dá uma dica". */
    GUIDE,

    GOAL,

    /** Beside [GOAL] where it speaks of more than one. */
    GOALS,

    /** "Quanto falta". */
    MISSING, REACHES, IN_A_ROW, LAST_TIME, FIRST_TIME, LAST_ONE,

    NORMAL, USUALLY, ENOUGH, GOOD, BAD, HIGH, LOW, MUCH, LITTLE, LATE, EARLY, REGULAR, NEED, EVER,

    EACH, HISTORY,

    /** One thing changes another, and the other way round. */
    AFFECTS, AFFECTED_BY, RELATION, MAKES, THE_MORE, WHAT_AFFECTS,

    /** What begins the telling of the days that are meant: "quando", "nos dias em que", "com". */
    IF, WITH, WITHOUT, AFTER,

    OR_MORE, OR_LESS, ALL_OF_IT,

    /** Parts of the day, which only some numbers are told by. */
    AT_NIGHT, BY_DAY,

    /** "Que horas do dia", "em que parte do dia". Only what is a time of the day can be told so. */
    HOUR_OF_DAY,

    /** Beside a [Sense.Clock] that the words hold to be one, "às 7": no seven hours, and as near to it as people say such a thing. */
    O_CLOCK,

    /** Beside an amount, or what it is compared by, where it says how much there was and not by how much it changed: "caiu para 80", "subiu acima de 160". */
    LEVEL,

    /** What was spoken of last: "isso". */
    THIS,

    /** What somebody says who has something, or fears it: "estou com". */
    HAVE;

    companion object {
        /** What puts things in an order, the first of which is asked for. */
        val RANKING = arrayOf(OF_ALL, GREATEST, SMALLEST, LONGEST, SHORTEST, FASTEST, SLOWEST, BETTER, WORSE, RECORD)
        val COMPARATIVES = arrayOf(MORE, LESS, BETTER, WORSE, LATER, EARLIER)
        val CHANGING = arrayOf(UP, DOWN, IMPROVES, WORSENS, CHANGES)
        val JUDGING = arrayOf(GOOD, BAD, HIGH, LOW, ENOUGH, LITTLE, MUCH, LATE, EARLY)
        val SUPERLATIVES = arrayOf(OF_ALL, GREATEST, SMALLEST, RECORD, LONGEST, SHORTEST, FASTEST, SLOWEST)
    }
}

internal enum class Tense {
    /** What somebody does, or is used to doing. */
    PRESENT,

    /** How something is now: "está", "é". */
    IS,
    PAST,
}

internal enum class Verb {
    SLEEP, WAKE, GO_TO_BED, FALL_ASLEEP,

    /** To need some time until one sleeps. */
    DOZE_OFF, STAY_AWAKE, WALK, RUN, RIDE, SWIM, TRAIN, LIFT, WEIGH, LOSE, GAIN, DRINK, EAT, BURN, CLIMB, STAND, BREATHE, USE, STRESS, MEDITATE, MEASURE, REST, MOVE,
}

/** What a number is counted in, and how many of the first unit of its [kind] it is. */
internal enum class Measure(private val kind: Kind, private val size: Double = 1.0) {
    MINUTES(Kind.TIME), HOURS(Kind.TIME, 60.0), SECONDS(Kind.TIME, 1 / 60.0),
    METERS(Kind.LENGTH), KM(Kind.LENGTH, 1_000.0), MILES(Kind.LENGTH, 1_609.344),
    KG(Kind.MASS), POUNDS(Kind.MASS, 0.45359237), GRAMS(Kind.MASS, 0.001),
    MILLILITERS(Kind.VOLUME), LITERS(Kind.VOLUME, 1_000.0), GLASSES(Kind.VOLUME, 250.0), OUNCES(Kind.VOLUME, 29.5735),
    STEPS(Kind.STEPS), KCAL(Kind.ENERGY), BPM(Kind.PULSE), PERCENT(Kind.PERCENT), POINTS(Kind.POINTS), DEGREES(Kind.HEAT), FLOORS(Kind.FLOORS), TIMES(Kind.TIMES),
    KMH(Kind.SPEED), MPH(Kind.SPEED, 1.609344),

    /** Minutes for each kilometre, or for each mile: the less, the faster. */
    PACE(Kind.PACE), MILE_PACE(Kind.PACE, 1 / 1.609344),
    DAYS(Kind.DAYS), NIGHTS(Kind.DAYS), WEEKS(Kind.DAYS), MONTHS(Kind.DAYS), YEARS(Kind.DAYS), WEEKDAYS(Kind.DAYS), SPORTS(Kind.SPORTS);

    enum class Kind { TIME, LENGTH, MASS, VOLUME, STEPS, ENERGY, PULSE, PERCENT, POINTS, HEAT, FLOORS, TIMES, SPEED, PACE, DAYS, SPORTS }

    /** How many of [own] one of these is. Null where one can't be turned into the other. */
    fun into(own: Measure): Double? = if (kind == own.kind) size / own.size else null

    /** Whether it counts days. */
    val ofDays: Boolean get() = kind == Kind.DAYS

    /** What is ranked where somebody asks for the best of these. */
    val grain: Grain? get() = when (this) {
        DAYS, NIGHTS -> Grain.DAY
        WEEKS -> Grain.WEEK
        MONTHS -> Grain.MONTH
        YEARS -> Grain.YEAR
        WEEKDAYS -> Grain.WEEKDAY
        SPORTS -> Grain.SPORT
        else -> null
    }
}

/** Some days as they were spoken of. For what is measured asleep the day of a single one depends on what is asked. */
internal data class Period(
    val first: LocalDate?,
    val last: LocalDate,
    val kind: Kind = Kind.SPAN,
    /** Where two times were named as the two ends of one: they may have been meant as two. */
    val ends: Pair<Period, Period>? = null,
    /** What it is one of, so that the one before can be told. */
    val grain: Grain? = null,
    /** Words like "ontem", which are told from today. */
    val near: Boolean = false,
    /** Whether the words speak of the night, so that it is what is asked about where nothing else is. */
    val night: Boolean = false,
    /** Where the words can also mean the last one of something: "a última noite com menos de 5 horas". */
    val lastOne: Boolean = false,

    /** All the time since then, which the same words mean of what goes on: "durmo mal há 2 meses". */
    val during: Period? = null,
    /** Whether it goes on from the last night, "quanto dormi hoje?", "e ontem?": alone, "ontem" would be that same night. */
    val apart: Boolean = false,
    /** Whether a sleep was asked by it, so that whatever else is measured asleep is of that same night: "quanto dormi ontem, e a VFC?". */
    val slept: Boolean = false,
) {
    enum class Kind {
        /** One day. A night asked by it is the one that began on its evening. */
        DAY,

        /** One night, by the day it ended on. */
        NIGHT,
        SPAN,
    }
}

/** Some words in a row, and all that they can mean. */
internal class Chunk(
    val from: Int,
    val to: Int,
    senses: List<Sense>,
    /** As it was typed. */
    val said: String = "",
    /** Whether there was a comma before it, or what else parts one thing from another. */
    val pause: Boolean = false,
    /** Whether it isn't from this question, but from the one it goes on from. */
    val old: Boolean = false,
    /** Whether it was said of something else in the same breath, and only taken over here. */
    val taken: Boolean = false,
    /** Where it stood in what was typed, whatever was put before it since. */
    val place: Int = from,
) {
    var senses: List<Sense> = senses
        private set
    var used: Boolean = false

    /** Whether a rule leaves it out of the answer, so that whoever asked is told so. */
    var missed: Boolean = false

    /** What is around the words left only these. */
    fun means(vararg senses: Sense) {
        this.senses = senses.toList()
    }

    /** Its days are those of a sleep. */
    fun slept() {
        senses = senses.map { sense ->
            when (sense) {
                is Sense.Time -> Sense.Time(sense.period.copy(slept = true))
                is Sense.Days -> sense.copy(last = sense.last?.copy(slept = true))
                else -> sense
            }
        }
    }

    /** The same words not used yet, at the place [from] among others. */
    fun at(from: Int, old: Boolean = this.old): Chunk = Chunk(from, from + 1, senses, said, pause, old, taken = false, place)
    fun again(taken: Boolean = false): Chunk = Chunk(from, to, senses, said, pause, old, taken, place)
    fun meaning(sense: Sense): Chunk = Chunk(from, to, listOf(sense), said, pause, old, taken, place)

    inline fun <reified T : Sense> the(): T? = senses.firstNotNullOfOrNull { it as? T }
    operator fun contains(cue: Cue): Boolean = cue in senses
    fun any(vararg cues: Cue): Boolean = cues.any { it in senses }
    val filler: Boolean get() = senses.any { it is Sense.Filler }

    /** The days in a row it tells. */
    val period: Period? get() = the<Sense.Time>()?.period
    val time: Boolean get() = period != null

    /** Whether it tells days of a kind. */
    val kind: Boolean get() = the<Sense.Days>() != null
    val unit: Measure? get() = the<Sense.Of>()?.unit
    val many: Boolean get() = the<Sense.Of>()?.many == true
    val values: List<Sense.Value> get() = senses.filterIsInstance<Sense.Value>()

    /** Whether it speaks of what was, of what is usual or of how something is now. */
    val tenses: List<Tense> get() = senses.mapNotNull { (it as? Sense.Act)?.tense ?: (it as? Sense.Told)?.tense ?: (it as? Sense.Filler)?.tense }

    override fun toString(): String = "$said$senses"
}
