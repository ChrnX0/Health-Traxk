package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Day
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.expm1
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How much more is lifted in an exercise than before, by the best set of each session: with a load, what it comes to for one repetition, and with none
 * the repetitions. It is told as a range, for the same person lifts more on one day than on another: the heaviest load for one repetition, tried again,
 * comes out 4.2 % apart in the middle of 32 studies (0.5 to 12.1 %; Grgic et al. 2020, https://doi.org/10.1186/s40798-020-00260-z).
 */
public data class LiftTrend(
    /** Whether it goes by the sets with a load. If not, by those with none but the body's own. */
    val loaded: Boolean,
    /** The last [WEEKS] weeks. */
    val weeks: Stretch,
    /** The last year, by its first eight weeks and its last eight. Null with less than half a year from one to the other, or too few sessions in either. */
    val year: Stretch?,
) {
    /**
     * From the session that began at [from] to the one that began at [to]. The [sessions] are those that the [change] comes from, and as many as are
     * [light] were left out. Without a change there are too few of them yet: it takes [MIN_SESSIONS] over [MIN_DAYS] days.
     */
    public data class Stretch(val from: Long, val to: Long, val sessions: Int, val light: Int, val change: Change?)

    /** At least [low] and at most [high] more at the end than at the beginning: in per cent with a load, in repetitions with none. Less when below zero. */
    public data class Change(val low: Int, val high: Int) {
        val more: Boolean get() = low > 0
        val less: Boolean get() = high < 0
    }

    /** The best set of the session that began at [start], on a [day] counted from 1970. */
    private class Best(val start: Long, val day: Long, val worth: Double, val reps: Int) {
        val at: Double get() = start / 86_400.0
    }

    public companion object {
        public const val WEEKS: Int = 12
        public const val MIN_SESSIONS: Int = 6
        public const val MIN_DAYS: Int = 28

        /** So many weeks at the beginning of a year are held against as many at its end. */
        public const val END_WEEKS: Int = 8

        /** What the [days] of an exercise tell on the day of [today]. Null when it wasn't done in the last [WEEKS] weeks. */
        public fun of(days: List<Day>, today: LocalDate, zone: ZoneId): LiftTrend? {
            val now = today.toEpochDay()
            val known = days.map { it to Instant.ofEpochSecond(it.session).atZone(zone).toLocalDate().toEpochDay() }
                .filter { (_, day) -> day in now - YEAR_DAYS - NEAR_DAYS..now }.sortedBy { (it, _) -> it.session }
            val recent = { b: Best -> b.day > now - 7 * WEEKS }
            val (loaded, bests) = listOf(true, false).map { loaded -> loaded to known.mapNotNull { (it, day) -> best(it, day, loaded) } }.maxBy { (_, b) -> b.count(recent) }
            val (light, counted) = bests.partition { isLight(it, bests) }
            val all = bests.filter(recent).ifEmpty { return null }
            val weeks = counted.filter(recent)
            val change = if (weeks.size >= MIN_SESSIONS && weeks.last().day - weeks.first().day >= MIN_DAYS) {
                val length = weeks.last().at - weeks.first().at
                change(weeks, loaded) { it.at / length }
            } else {
                null
            }
            val told = weeks.ifEmpty { all }
            return LiftTrend(
                loaded, Stretch(told.first().start, told.last().start, weeks.size, light.count(recent), change),
                year(counted.filter { it.day > now - YEAR_DAYS }, light, loaded),
            )
        }

        /** By its two ends and not by a line through all of it: what is won in a year is mostly won early in it. */
        private fun year(counted: List<Best>, light: List<Best>, loaded: Boolean): Stretch? {
            val first = counted.firstOrNull() ?: return null
            val last = counted.last()
            if (last.day - first.day < HALF_YEAR_DAYS) return null
            val early = { b: Best -> b.day in first.day..<first.day + END_DAYS }
            val late = { b: Best -> b.day > last.day - END_DAYS }
            val ends = counted.filter { early(it) || late(it) }
            if (minOf(ends.count(early), ends.count(late)) < MIN_AT_END) return null
            return Stretch(first.start, last.start, ends.size, light.count { early(it) || late(it) }, change(ends, loaded) { if (late(it)) 1.0 else 0.0 })
        }

        /** The change of [bests] as [x] goes from 0 to 1. */
        private fun change(bests: List<Best>, loaded: Boolean, x: (Best) -> Double): Change {
            val (middle, half) = if (loaded) line(bests, x, { ln(it.worth) }, PER_REP) else line(bests, x, { it.reps.toDouble() }, 0.0)
            val told = { v: Double -> (if (loaded) 100 * expm1(v) else v).roundToInt() }
            return Change(told(middle - half), told(middle + half))
        }

        /**
         * The straight line of [y] by [x], and how far to each side the true one may be, 95 times in 100. Good days and bad days come in runs, so sessions
         * near one another say less than as many far apart: half of what makes a session differ is taken to be shared with the next ones, and to fade. A
         * change of [doubt] for each repetition more or less comes on top.
         */
        private fun line(bests: List<Best>, x: (Best) -> Double, y: (Best) -> Double, doubt: Double): Pair<Double, Double> {
            val n = bests.size
            fun centred(value: (Best) -> Double) = bests.map(value).let { v -> v.average().let { mean -> DoubleArray(n) { v[it] - mean } } }
            val xs = centred(x)
            val ys = centred(y)
            val spread = dot(xs, xs)
            val slope = dot(xs, ys) / spread
            val shared = Array(n) { i -> DoubleArray(n) { j -> if (i == j) 1.0 else SHARED * exp(-abs(bests[i].at - bests[j].at) / FADES_DAYS) } }
            // What a mean and a slope take away of n independent sessions, when they are not independent.
            val taken = listOf(DoubleArray(n) { 1 / sqrt(n.toDouble()) }, DoubleArray(n) { xs[it] / sqrt(spread) })
            val through = taken.map { t -> DoubleArray(n) { dot(shared[it], t) } }
            val both = taken.map { t -> through.map { dot(t, it) } }
            val left = n - both[0][0] - both[1][1]
            val leftTwice = shared.sumOf { dot(it, it) } - 2 * through.sumOf { dot(it, it) } + both.sumOf { row -> row.sumOf { it * it } }
            val one = DoubleArray(n) { ys[it] - slope * xs[it] }.let { dot(it, it) } / left
            val chance = quantile(maxOf(left * left / leftTwice, 1.0)) * sqrt(both[1][1] / spread * one)
            return slope to hypot(chance, NORMAL * doubt * dot(xs, centred { it.reps.toDouble() }) / spread)
        }

        private fun dot(a: DoubleArray, b: DoubleArray): Double = a.indices.sumOf { a[it] * b[it] }

        /** How many standard errors leave out 5 in 100 when the error itself comes from [free] sessions: Student's t, by the first terms of its series. */
        internal fun quantile(free: Double): Double {
            val z = NORMAL * NORMAL
            val terms = (z + 1) / (4 * free) + ((5 * z + 16) * z + 3) / (96 * free * free) + (((3 * z + 19) * z + 17) * z - 15) / (384 * free * free * free)
            return NORMAL * (1 + terms)
        }

        /** Far less than the second best of the sessions near it, as in a week of light ones. The best alone may be a load typed wrong. */
        private fun isLight(best: Best, all: List<Best>): Boolean {
            val near = all.filter { abs(it.day - best.day) <= NEAR_DAYS }.map { it.worth }.sortedDescending()
            return best.worth < LIGHT * near[if (near.size > 2) 1 else 0]
        }

        private fun best(session: Day, day: Long, loaded: Boolean): Best? =
            session.sets.mapNotNull { set -> worth(set, loaded)?.let { Best(session.session, day, it, set.reps) } }.maxByOrNull { it.worth }

        /** What a set comes to for one repetition: kilograms, or times the body's own load when it has no other. Null for a set that isn't about that. */
        private fun worth(set: Entry, loaded: Boolean): Double? {
            val kg = if (loaded) set.kg?.takeIf { it > 0 && set.reps <= MOST_REPS } else 1.0.takeIf { set.kg == null }
            return kg?.takeIf { set.reps > 0 }?.let { StrengthRecords.oneRepMax(it, set.reps) ?: (it * (1 + set.reps / 30.0)) }
        }

        private const val NORMAL = 1.959964

        // What follows is the app's choice, tried on made-up people of nine ways to train. Of those whose strength stayed the same, 3 in 100 are told of a
        // change in twelve weeks, and up to 8 with some of the ways.

        /** Epley's equation takes over where Brzycki's ends, at ten repetitions, where both give the same. With more than these nothing comes near. */
        private const val MOST_REPS = 30

        /** The share of what a set comes to by which one repetition more or less may mislead: people who lift the same once differ in how often they lift less of it. */
        private const val PER_REP = 0.01
        private const val LIGHT = 0.88
        private const val NEAR_DAYS = 14L
        private const val SHARED = 0.5
        private const val FADES_DAYS = 14.0
        private const val YEAR_DAYS = 365L
        private const val HALF_YEAR_DAYS = 26 * 7L
        private const val END_DAYS = END_WEEKS * 7L
        private const val MIN_AT_END = 4
    }
}
