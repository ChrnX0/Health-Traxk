package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.HomePressure.Part
import club.touchtech.openmemeband.protocol.activity.HomePressure.Reading
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * The days of measuring that an average at home takes, gone through one by one: three readings each morning and three each evening, for four to six days,
 * as the guideline of [HomePressure] asks. What counts is what counts there, and the average is only told there.
 */
public object PressureWeek {
    /** How many readings each morning and each evening asks for. */
    public const val EACH: Int = 3

    /** The lengths to choose from. A day may be added at the end, up to the [HomePressure.WEEK] that an average looks at. */
    public val LENGTHS: IntRange = HomePressure.DAYS..6

    /** To measure for [days] days, the first of them [from], in the morning at [morning] and in the evening at [evening]. */
    public data class Plan(val from: LocalDate, val days: Int, val morning: LocalTime, val evening: LocalTime) {
        val to: LocalDate get() = from.plusDays(days - 1L)

        /** Every morning and every evening, in their order. */
        internal val turns: List<Turn>
            get() = (0L until days).flatMap { i -> listOf(Turn(Part.MORNING, from.plusDays(i), morning), Turn(Part.EVENING, from.plusDays(i), evening)) }

        private fun Turn(part: Part, day: LocalDate, hour: LocalTime) = Turn(day, part, (if (hour < HomePressure.DAY_STARTS) day.plusDays(1) else day).atTime(hour))
    }

    /** The morning or the evening of [day], to be measured at [at]. */
    public data class Turn(val day: LocalDate, val part: Part, val at: LocalDateTime) {
        internal val starts: LocalDateTime get() = day.atTime(if (part == Part.MORNING) HomePressure.DAY_STARTS else HomePressure.EVENING_STARTS)

        /** What is measured from here on is of no use to it. */
        val ends: LocalDateTime get() = if (part == Part.MORNING) day.atTime(HomePressure.MORNING_ENDS) else day.plusDays(1).atTime(HomePressure.DAY_STARTS)
    }

    /** The [turn] that goes on, with [left] of its readings still to be taken. */
    public data class Due(val turn: Turn, val left: Int)

    /** How many readings that count [day] has. */
    public data class Day(val day: LocalDate, val morning: Int, val evening: Int)

    /** The [days] more days of measuring that would be enough, and the [plan] with them. */
    public data class More(val plan: Plan, val days: Int)

    /** How far a plan has come. */
    public data class Progress(
        val days: List<Day>,
        /** Which of the [days] goes on, from one up. Null before the first and once it is [over]. */
        val number: Int?,
        val due: Due?,
        /** The first one that is yet to begin. */
        val next: Turn?,
        val over: Boolean,
        /** Whether the seven days up to its last reading, which may begin before it, have what an average takes. */
        val enough: Boolean,
        /** It has been [over] for so long, or so much was measured since, that it says nothing of the average that is told now. */
        val gone: Boolean,
        /** What would make it [enough], once it is [over]. Null where that is more than the [HomePressure.WEEK] an average looks at. */
        val more: More?,
    )

    /** The first day of a plan made at [now]: whole mornings and evenings only. */
    public fun firstDay(now: LocalDateTime): LocalDate = HomePressure.day(now).let { if (HomePressure.part(now) == Part.MORNING) it else it.plusDays(1) }

    /** Whether what is measured at [hour] is of this [part]. */
    public fun fits(part: Part, hour: LocalTime): Boolean = HomePressure.part(LocalDate.EPOCH.atTime(hour)) == part

    public fun progress(plan: Plan, readings: List<Reading>, now: LocalDateTime): Progress {
        val out = HomePressure.leftOut(readings)
        val counted = readings.filterIndexed { i, _ -> out[i] == null }.groupingBy { HomePressure.day(it.at) to HomePressure.part(it.at) }.eachCount()
        fun taken(day: LocalDate, part: Part) = counted[day to part] ?: 0
        val turns = plan.turns
        val last = turns.last()
        val over = now >= last.ends || taken(last.day, last.part) >= EACH
        val measured = readings.map { HomePressure.day(it.at) }
        fun enough(until: LocalDate?) = until != null && HomePressure.period(readings, until).enough
        val enough = enough(measured.filter { it in plan.from..plan.to }.maxOrNull())
        val later = measured.maxOrNull()?.takeIf { it > plan.to }
        val today = HomePressure.day(now)
        return Progress(
            days = (0L until plan.days).map { plan.from.plusDays(it) }.map { Day(it, taken(it, Part.MORNING), taken(it, Part.EVENING)) },
            number = if (over || today < plan.from) null else (today.toEpochDay() - plan.from.toEpochDay()).toInt() + 1,
            due = under(plan, now)?.takeIf { !over }?.let { Due(it, EACH - taken(it.day, it.part)) }?.takeIf { it.left > 0 },
            next = turns.firstOrNull { it.starts > now }?.takeIf { !over },
            over, enough,
            gone = over && (today > plan.to.plusDays(HomePressure.WEEK.toLong()) || later != null && (enough || enough(later))),
            more = if (over && !enough) more(plan, readings, now) else null,
        )
    }

    /** The fewest whole days that do it, if all of them are measured, the first of them the next that can still be. */
    private fun more(plan: Plan, readings: List<Reading>, now: LocalDateTime): More? {
        val next = firstDay(now)
        val before = (next.toEpochDay() - plan.from.toEpochDay()).toInt()
        return (1..HomePressure.WEEK - before).map { More(plan.copy(days = before + it), it) }.firstOrNull { (longer, _) ->
            val made = longer.turns.filter { it.day >= next }.flatMap { turn -> List(EACH) { Reading(turn.at, 120.0, 80.0) } }
            HomePressure.period(readings + made, longer.to).enough
        }
    }

    /** What there is to be reminded of at [now]: its hour has come and it isn't over. */
    public fun called(plan: Plan, now: LocalDateTime): Turn? = under(plan, now)?.takeIf { it.at <= now }

    /** The one whose hour comes next. */
    public fun next(plan: Plan, now: LocalDateTime): Turn? = plan.turns.firstOrNull { it.at > now }

    /** The one that goes on at [now], whether its hour has come or not. */
    private fun under(plan: Plan, now: LocalDateTime): Turn? = plan.turns.firstOrNull { now >= it.starts && now < it.ends }
}
