package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import club.touchtech.openmemeband.protocol.overview.NumberKind
import java.time.LocalDate
import kotlin.math.roundToInt

/** What a day has of the number that is asked about, or the night that ended on it. */
internal class Day(
    val day: Long,
    val value: Double,
    /** The lower one of a blood pressure. */
    val lower: Double? = null,
    /** How much it counts in an average: for as many readings as it has, or as many hours. */
    val weight: Double = 1.0,
    /** The other app that tells it, or null for this app's own devices. */
    val app: String? = null,
    /** Who measured it. What comes from two of them is never held against each other. */
    val source: String? = null,
) {
    val date: LocalDate get() = LocalDate.ofEpochDay(day)
    val amount: Amount get() = Amount(value, lower)
}

/** Something that days have a number of: one of the health, how often something was done, or whether something was so. */
internal class Track(
    val about: About,
    /** Its key, where it is a number of [AskNumbers]. */
    val key: String?,
    val kind: AskNumbers.Kind,
    val number: NumberKind,
    /** The first day it could be known of. Null when it never was known. */
    val begun: Long?,
    /** Whether a day without any has none of it, and isn't one that nobody knows of. */
    val none: Boolean = false,
    /** Whether what a day has of it comes after the night, see [AskNumbers.ofTheMorning]. */
    val ofTheMorning: Boolean = false,
    private val read: (first: Long, last: Long) -> List<Day>,
) {
    /** Whether today isn't known before it is over. */
    val wholeDay: Boolean get() = none || number.wholeDay

    val pressure: Boolean get() = key in AskNumbers.PRESSURES

    /** Whether what a day has of it can only get more while it goes on. */
    val grows: Boolean get() = none || kind.adds && !ofTheMorning || key == "hr_max"

    /** Those from [first], or from the first there is, to [last], oldest first. */
    fun days(first: Long?, last: Long): List<Day> {
        val from = maxOf(begun ?: return emptyList(), first ?: Long.MIN_VALUE)
        if (from > last) return emptyList()
        val there = read(from, last)
        if (!none) return there
        val known = there.associateBy { it.day }
        return (from..last).map { known[it] ?: Day(it, 0.0) }
    }

    /** The last one up to [until]. Most are of these days, and years of them needn't be read for that. */
    fun newest(until: Long): Day? = LOOK_BACK.firstNotNullOfOrNull { back -> days(back?.let { until - it }, until).lastOrNull() }

    /** What [days] have on average. Null without any. */
    fun average(days: List<Day>): Amount? {
        if (days.isEmpty()) return null
        if (kind.clock) return Amount(TwoGroups.unrolled(days.map { it.value }).average().mod(DAY_MINUTES))
        val weights = days.sumOf { it.weight }
        fun of(value: (Day) -> Double) = (if (weights > 0) days.sumOf { value(it) * it.weight } / weights else days.map(value).average()).let {
            // As its own page tells it, which holds the same whole number against the limit.
            if (pressure) it.roundToInt().toDouble() else it
        }
        return Amount(of { it.value }, if (days.all { it.lower != null }) of { it.lower!! } else null)
    }

    /** What they have together. Null for what doesn't add up. */
    fun total(days: List<Day>): Double? = if (kind.adds) days.sumOf { it.value } else null

    /** [value] as the pages write it. How many days were so is a share of them. */
    fun written(value: Double): Double = when {
        about is About.Tag && !none -> (value * 100).roundToInt() / 100.0
        else -> (about as? About.Workouts)?.figure?.written(value) ?: AskNumbers.written(key, value)
    }

    /** What is left of [amount] without [by] of it. */
    fun less(amount: Amount, by: Amount): Amount =
        Amount((amount.value - by.value).let { if (kind.clock) it.mod(DAY_MINUTES) else it }, if (amount.lower != null && by.lower != null) amount.lower - by.lower else null)

    /** Where [value] comes among others: a bedtime past midnight is later than one of the evening. */
    fun place(value: Double): Double = if (key == BEDTIME) (value - DAY_MINUTES / 2).mod(DAY_MINUTES) else value

    companion object {
        const val DAY_MINUTES: Double = 24 * 60.0
        const val BEDTIME: String = "bedtime"
        private val LOOK_BACK = listOf(56L, 400L, null)
    }
}

/** The days from [first] to [last] of a [track] that a question is about. */
internal class Chosen(
    val track: Track,
    val first: Long,
    val last: Long,
    val days: List<Day>,
    /** How many there were that it could be known of. */
    val wanted: Int,
    /** Whether they were asked for from before it was known at all. */
    val cut: Boolean,
    /** Whether they are only some of the days in that time. */
    val some: Boolean,
    private val today: Long,
    all: () -> List<Long> = { emptyList() },
) {
    /** All days that are asked for, whether anything is known of them or not. */
    val all: List<Long> by lazy(LazyThreadSafetyMode.NONE, all)

    /** Without today while it isn't over: half a day would pull an average down. It is all there is for whoever has just begun. */
    val over: List<Day> = if (track.wholeDay) days.filter { it.day != today }.ifEmpty { days } else days

    /** What an answer from [of] stands on: all that is known, but for a day that isn't over yet. */
    fun basis(of: List<Day> = days): Basis = part(of).copy(wanted = wanted - (days.size - of.size))

    /** The same of some of them that are looked at by themselves: how many there could be of these nobody knows. */
    fun part(of: List<Day>): Basis = Basis(
        first, last, of.size, of.size, of.filter { it.value != 0.0 || !track.none }.groupingBy { it.app }.eachCount(), cut, open = track.wholeDay && of.any { it.day == today },
    )
}

/** Which part of the day [Which.Part] asks for, if any. */
internal val List<Which>.part: HomePressure.Part? get() = firstNotNullOfOrNull { (it as? Which.Part)?.part }

/** Whether [day] is one of work. Null where nobody told on which days that is. */
internal fun WorkCalendar?.works(day: Long): Boolean? = this?.works(LocalDate.ofEpochDay(day))
