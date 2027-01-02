package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.ExternalDays
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * What a scale says over time. One weighing says little: from one day to the next the water in the body alone moves it by a kilo, and what is lost in a week
 * is less than that. So the weight is told by a trend, in which each day weighs a tenth less than the one after it, and a change of the trend counts only
 * once it is more than water. In two weeks without a diet people move by up to 1.2 kg, most of it water (https://doi.org/10.14814/phy2.13336), and single
 * weighings lie about 1% from the line through them (https://doi.org/10.1371/journal.pone.0232152).
 *
 * The margins were tried on public series of three people and on made-up ones with nothing changing: a weight that stays the same is told as changed on
 * 1 to 5 days in 100, and one that falls by half a percent a week is told after about five weeks.
 */
public object ScaleTrend {
    /** Against the day after it. Those of the last week make half of the trend, and those of a month ago almost nothing. */
    private const val OLDER = 0.9

    /** The trend stands firm on this many days with a weighing within [WEEKS], which someone who does it once a week has. */
    public const val FIRM_DAYS: Int = 3

    /** Four weeks, in days. */
    public const val WEEKS: Int = 28

    /** The fewest days between the two ends of a change. */
    public const val APART: Int = 14

    /** What water alone can change, as a part of the weight, and what a scale gets wrong of the fat, in points of the percentage. With few weighings both are more. */
    public const val WATER: Double = 0.02
    private const val WATER_OF_FEW = 0.03
    public const val FAT_POINTS: Double = 2.6
    private const val FAT_POINTS_OF_FEW = 4.0

    /** Whoever steps on the scale again wants to be sure of the same weighing. */
    private val AGAIN = Duration.ofMinutes(10)

    /** How far from those around it a weighing is somebody else's, as a part of the weight, and how far around it they are looked for. */
    private const val ODD = 0.05
    private val AROUND = Duration.ofDays(14)

    /** One figure of the scale: the weight in kilos, or the fat in percent of it. [at] is by the clock of the place where it was taken. */
    public data class Reading(val at: LocalDateTime, val value: Double)

    /** What the scale told on a day, and the trend up to it. */
    public data class Day(
        val day: LocalDate,
        val value: Double,
        val trend: Double,
        /** Whether the trend has enough days under it, so that a single odd one doesn't carry it away. */
        val firm: Boolean,
    )

    /** From the trend of one day to that of another, [APART] days later or more. */
    public data class Change(val from: Day, val to: Day) {
        /** The difference of the two numbers as they are told: whoever takes one from the other on the page gets this one. */
        val by: Double get() = tenths(tenths(to.trend) - tenths(from.trend))
        val days: Int get() = ChronoUnit.DAYS.between(from.day, to.day).toInt()

        /** One of the ends stands on so few weighings that it takes more to believe the change. */
        val few: Boolean get() = !from.firm || !to.firm
    }

    /** The two parts of a weight, in kilos: the fat that a scale sees, [percent] of it, and all the rest. As they are told, they add up. */
    public class Parts(weight: Double, percent: Double) {
        public val weight: Double = tenths(weight)
        public val percent: Double = tenths(percent)
        public val fat: Double = tenths(this.weight * this.percent / 100)
        public val lean: Double = tenths(this.weight - fat)
    }

    /**
     * How the two parts of the weight changed between two days, in kilos, and what each has to pass to be more than an error. The fat is a share of the weight
     * that the scale gets wrong. The rest is what is left of the weight, so it has that error too and, besides, the water, nearly all of which is in it: with the
     * margin of the fat alone, a lean mass that stays the same would be told as changed on up to 10 days in 100, and with both on up to 4.
     */
    public class PartsChange(public val from: Parts, public val to: Parts, public val since: LocalDate, few: Boolean) {
        public val fat: Double = tenths(to.fat - from.fat)
        public val lean: Double = tenths(to.lean - from.lean)
        public val fatMargin: Double = tenths(from.weight * fatPoints(few) / 100)
        public val leanMargin: Double = tenths(hypot(fatMargin, tenths(from.weight * waterShare(few))))
        public val fatChanged: Boolean get() = abs(fat) > fatMargin
        public val leanChanged: Boolean get() = abs(lean) > leanMargin
    }

    /** The day that a weighing counts for: before four in the morning it is still the day before. */
    public fun day(at: LocalDateTime): LocalDate = HomePressure.day(at)

    /**
     * The places in [weighings] of those that can hardly be of the same person: too far from the middle one of all others within two weeks, of which there have to
     * be two or more. The furthest goes first, since it also pulls the middle of the good ones towards itself. A weight that nobody has ([Weights.RANGE]), as a 0
     * that another app wrote, is among them from the start and weighs in no middle.
     */
    public fun odd(weighings: List<Reading>): Set<Int> {
        val left = weighings.indices.filter { weighings[it].value.toFloat() in Weights.RANGE }.sortedBy { weighings[it].at }.toMutableList()
        fun near(place: Int): List<Int> {
            val at = weighings[left[place]].at
            var first = place
            while (first > 0 && Duration.between(weighings[left[first - 1]].at, at) <= AROUND) first--
            var last = place
            while (last < left.lastIndex && Duration.between(at, weighings[left[last + 1]].at) <= AROUND) last++
            return (first..last).toList()
        }
        fun away(place: Int): Double {
            val others = (near(place) - place).map { weighings[left[it]].value }
            if (others.size < 2) return 0.0
            val middle = middle(others)
            return abs(weighings[left[place]].value - middle) / middle
        }
        val away = left.indices.map(::away).toMutableList()
        while (left.isNotEmpty()) {
            val furthest = away.indices.maxBy { away[it] }
            if (away[furthest] <= ODD) break
            val touched = near(furthest).filter { it != furthest }.map { if (it > furthest) it - 1 else it }
            left.removeAt(furthest)
            away.removeAt(furthest)
            touched.forEach { away[it] = away(it) }
        }
        return weighings.indices.toSet() - left.toSet()
    }

    private fun middle(values: List<Double>): Double = values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    /**
     * One figure for each day that has [readings], oldest first, and the trend up to it. Only the first weighing of a day counts, with those that repeat it
     * right away: most people do it in the morning, and by the evening the same person weighs more.
     */
    public fun days(readings: List<Reading>): List<Day> {
        val figures = readings.groupBy { day(it.at) }.toSortedMap().map { (day, all) ->
            val first = all.minOf { it.at }
            day to middle(all.filter { Duration.between(first, it.at) <= AGAIN }.map { it.value })
        }
        var sum = 0.0
        var weights = 0.0
        return figures.mapIndexed { i, (day, value) ->
            val older = if (i == 0) 0.0 else OLDER.pow(ChronoUnit.DAYS.between(figures[i - 1].first, day).toDouble())
            sum = sum * older + value
            weights = weights * older + 1
            Day(day, value, sum / weights, firm = i + 1 >= FIRM_DAYS && figures[i + 1 - FIRM_DAYS].first > day.minusDays(WEEKS.toLong()))
        }
    }

    /**
     * How the trend changed in the [reach] days up to [until], out of all the [days]. It ends at the last weighing in them, and starts where the trend stood
     * as they began: at the last weighing up to their first day, or up to two weeks before the end for whoever stopped soon after it. One of more than four weeks
     * before them is too old, and the first in them takes its place. If the trend isn't firm there but is within the next four weeks, it starts then.
     * Null without two ends [APART] days from each other.
     */
    public fun change(days: List<Day>, until: LocalDate, reach: Int): Change? {
        val first = until.minusDays(reach - 1L)
        val to = days.lastOrNull { it.day in first..until } ?: return null
        val latest = to.day.minusDays(APART.toLong())
        val before = days.lastOrNull { it.day <= minOf(first, latest) && it.day > first.minusDays(WEEKS.toLong()) }
        val starts = listOfNotNull(before) + days.filter { it.day > first && it.day <= latest }
        val from = starts.firstOrNull { it.firm && it.day < starts.first().day.plusDays(WEEKS.toLong()) } ?: starts.firstOrNull() ?: return null
        return Change(from, to)
    }

    /**
     * What a change of the weight has to pass to be more than water, in kilos: 2% of the weight or, with few weighings, 3%. With 2% for those too, a weight that
     * stays the same would be told as changed on 1 day in 10.
     */
    public fun weightMargin(change: Change): Double = tenths(change.from.trend * waterShare(change.few))

    private fun waterShare(few: Boolean): Double = if (few) WATER_OF_FEW else WATER

    /**
     * What a change of the fat has to pass to be more than the scale's own error, in points of the percentage. Over some months the change that a scale for the home
     * sees lies up to 2.6 points from that of a laboratory (https://doi.org/10.1017/S0007114522003749).
     */
    public fun fatMargin(change: Change): Double = fatPoints(change.few)

    private fun fatPoints(few: Boolean): Double = if (few) FAT_POINTS_OF_FEW else FAT_POINTS

    public fun weightChanged(change: Change): Boolean = abs(change.by) > weightMargin(change)

    public fun fatChanged(change: Change): Boolean = abs(change.by) > fatMargin(change)

    /** The two parts of the weight as the trends have them now. Null where the last fat and the last weight are more than four weeks from each other. */
    public fun parts(weights: List<Day>, fats: List<Day>): Parts? {
        val weight = weights.lastOrNull() ?: return null
        val fat = fats.lastOrNull() ?: return null
        return if (abs(ChronoUnit.DAYS.between(fat.day, weight.day)) > WEEKS) null else Parts(weight.trend, fat.trend)
    }

    /**
     * How they changed in the [reach] days up to [until], from where the [change] of the fat starts: whoever weighs may have a scale that sees the fat only since
     * lately. Null without such a start, or without a weight of the four weeks up to it.
     */
    public fun partsChange(weights: List<Day>, fats: List<Day>, until: LocalDate, reach: Int): PartsChange? {
        val now = parts(weights, fats) ?: return null
        val change = change(fats, until, reach) ?: return null
        val since = change.from.day
        val weight = weights.lastOrNull { it.day in since.minusDays(WEEKS.toLong())..since } ?: return null
        return PartsChange(Parts(weight.trend, change.from.trend), now, since, few = change.few || !weight.firm || !weights.last().firm)
    }

    /** A number with one decimal, as the page writes it: half of one goes up, and what a computer loses in a sum doesn't count. */
    public fun tenths(value: Double): Double = BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).setScale(1, RoundingMode.HALF_UP).toDouble()

    /**
     * A chart of [count] points of [step] days, the last one ending on [until]: each the average of its [days] and, as its second number, the trend at the last
     * of them. Null without any.
     */
    public fun points(days: List<Day>, until: LocalDate, count: Int, step: Int): List<ExternalDays.Point?> {
        val byDay = days.associateBy { it.day.toEpochDay() }
        return List(count) { i ->
            val to = until.toEpochDay() - (count - 1 - i).toLong() * step
            val from = to - step + 1
            val there = (from..to).mapNotNull(byDay::get)
            if (there.isEmpty()) null else ExternalDays.Point(from, to, there.map { it.value }.average(), there.last().trend)
        }
    }
}
