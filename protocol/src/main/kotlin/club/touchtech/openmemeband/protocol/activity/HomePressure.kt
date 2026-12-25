package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.ExternalDays
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.roundToInt

/**
 * Blood pressure taken at home, counted as a doctor counts it: a single reading says little, since it moves with everything, and the average of some days says a
 * lot. Which readings count, how many it takes and the limit are from the Brazilian guidelines: the one on measuring the pressure, of 2023
 * (https://www.scielo.br/j/abc/a/bCSMjJJ39tB9ZKHpsS7j7sz/), and the one on hypertension, of 2025 (https://www.scielo.br/j/abc/a/BXT7Vk4B9VKQnJFsJhgJ4Hn/).
 */
public object HomePressure {
    /** Below both of them, the average at home is a normal one. */
    public const val SYSTOLIC_LIMIT: Int = 130
    public const val DIASTOLIC_LIMIT: Int = 80

    /** The fewest whole days, those with a reading in the morning and one in the evening, that an average needs to be held against the limit. */
    public const val DAYS: Int = 4

    /** The guideline asks for four to six days within a week. */
    public const val WEEK: Int = 7

    /** Where a day begins, and its morning. Whoever goes to bed after midnight is still in the evening before. */
    public val DAY_STARTS: LocalTime = LocalTime.of(4, 0)
    public val MORNING_ENDS: LocalTime = LocalTime.NOON
    public val EVENING_STARTS: LocalTime = LocalTime.of(17, 0)

    /** [at] is by the clock of the place where it was taken. */
    public data class Reading(
        val at: LocalDateTime,
        val systolic: Double,
        val diastolic: Double,
        val pulse: Int? = null,
        /** The monitor noticed that the body moved, or that the cuff or the wrist wasn't as it has to be. */
        val badlyTaken: Boolean = false,
    )

    public enum class Part { MORNING, AFTERNOON, EVENING }

    /** Why a reading isn't in any average. */
    public enum class LeftOut {
        BADLY_TAKEN,

        /** Numbers that the guideline takes for a mistake. */
        UNLIKELY,
    }

    /** In whole numbers, half of one going up: what is told is also what is held against the limit. */
    public data class Average(val systolic: Int, val diastolic: Int, val pulse: Int?, val readings: Int) {
        /** One of the two is enough. */
        val high: Boolean get() = systolic >= SYSTOLIC_LIMIT || diastolic >= DIASTOLIC_LIMIT
    }

    /** What the readings from [from] to [to], both included, say together. The averages, [days] and [wholeDays] leave out those of [leftOut]. */
    public data class Period(
        val from: LocalDate,
        val to: LocalDate,
        val all: Average?,
        val morning: Average?,
        val evening: Average?,
        /** With a reading that counts. */
        val days: Int,
        /** Of them, those with one in the morning and one in the evening. */
        val wholeDays: Int,
        val leftOut: Map<LeftOut, Int>,
    ) {
        /** How many readings it takes to hold the average against the limit, with as many whole days as there are. */
        val needed: Int get() = needed(wholeDays)

        /** Enough to hold the average against the limit. */
        val enough: Boolean get() = (all?.readings ?: 0) >= needed && wholeDays >= DAYS
    }

    /** The fewest readings for that, with this many whole days: the guideline has one number for each of its plans, of four, five and six days. */
    public fun needed(wholeDays: Int): Int = when {
        wholeDays <= DAYS -> 14
        wholeDays == 5 -> 15
        else -> 18
    }

    /** The day that a reading counts for. */
    public fun day(at: LocalDateTime): LocalDate = if (at.toLocalTime() < DAY_STARTS) at.toLocalDate().minusDays(1) else at.toLocalDate()

    /** The guideline asks for readings in the morning and from dusk on. What is taken in between counts only in the average of all. */
    public fun part(at: LocalDateTime): Part = when (at.toLocalTime()) {
        in DAY_STARTS..<MORNING_ENDS -> Part.MORNING
        in MORNING_ENDS..<EVENING_STARTS -> Part.AFTERNOON
        else -> Part.EVENING
    }

    /**
     * For each of the [readings], in their order, why it stays out of the averages, or null when it counts. A reading is also held against the ones just before
     * and after it: the upper number of one is never under the lower number of the other. Only those of the same day are looked at, so that what counts
     * doesn't depend on how many days are read.
     */
    public fun leftOut(readings: List<Reading>): List<LeftOut?> {
        val alone = readings.map {
            when {
                it.badlyTaken -> LeftOut.BADLY_TAKEN
                !likely(it) -> LeftOut.UNLIKELY
                else -> null
            }
        }
        val apart = readings.indices.filter { alone[it] == null }.sortedBy { readings[it].at }.groupBy { day(readings[it].at) }.values.flatMap { apart(readings, it) }.toSet()
        return readings.indices.map { if (it in apart) LeftOut.UNLIKELY else alone[it] }
    }

    /**
     * Those of [ofDay], places in [readings], that go with none of the ones beside them. One between two goes first: the good ones around a wrong one
     * go together once it is out.
     */
    private fun apart(readings: List<Reading>, ofDay: List<Int>): List<Int> {
        var left = ofDay
        while (true) {
            val beside = left.indices.associateWith { listOfNotNull(left.getOrNull(it - 1), left.getOrNull(it + 1)) }
            val alone = beside.filter { (i, others) -> others.isNotEmpty() && others.none { goTogether(readings[left[i]], readings[it]) } }
            val most = alone.values.maxOfOrNull { it.size } ?: return ofDay - left.toSet()
            left = left.filterIndexed { i, _ -> alone[i]?.size != most }
        }
    }

    private fun likely(r: Reading) = r.systolic in 70.0..250.0 && r.diastolic in 40.0..140.0 && r.systolic - r.diastolic in 20.0..100.0

    private fun goTogether(one: Reading, other: Reading) = one.systolic >= other.diastolic && other.systolic >= one.diastolic

    /** Every one of the [readings] weighs the same. Null without any. */
    public fun average(readings: List<Reading>): Average? {
        if (readings.isEmpty()) return null
        val pulse = readings.mapNotNull { it.pulse }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        return Average(readings.map { it.systolic }.average().roundToInt(), readings.map { it.diastolic }.average().roundToInt(), pulse, readings.size)
    }

    /** What the last [days] days up to [until] say, out of all the [readings]. */
    public fun period(readings: List<Reading>, until: LocalDate, days: Int = WEEK): Period {
        val from = until.minusDays(days - 1L)
        val inside = readings.filter { day(it.at) in from..until }
        val out = leftOut(inside)
        val counted = inside.filterIndexed { i, _ -> out[i] == null }
        val byDay = counted.groupBy { day(it.at) }.values.map { ofDay -> ofDay.map { part(it.at) } }
        return Period(
            from, until,
            all = average(counted),
            morning = average(counted.filter { part(it.at) == Part.MORNING }),
            evening = average(counted.filter { part(it.at) == Part.EVENING }),
            days = byDay.size,
            wholeDays = byDay.count { Part.MORNING in it && Part.EVENING in it },
            leftOut = out.filterNotNull().groupingBy { it }.eachCount(),
        )
    }

    /** A chart of [count] points of [step] days, the last one ending on [until]: each the average of all its [readings], and null without any. */
    public fun points(readings: List<Reading>, until: LocalDate, count: Int, step: Int): List<ExternalDays.Point?> {
        val byDay = readings.groupBy { day(it.at).toEpochDay() }
        return List(count) { i ->
            val to = until.toEpochDay() - (count - 1 - i).toLong() * step
            val from = to - step + 1
            average((from..to).flatMap { byDay[it].orEmpty() })?.let { ExternalDays.Point(from, to, it.systolic.toDouble(), it.diastolic.toDouble()) }
        }
    }

    /** So high that even a single reading is worth a word: to rest and measure again, and to look for help with it. */
    public fun alarming(systolic: Double, diastolic: Double): Boolean = systolic >= 180 || diastolic >= 110
}
