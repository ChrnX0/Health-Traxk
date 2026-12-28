package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Day
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom

/**
 * Someone who doesn't exist and trains one exercise by a [plan], some days a week, to see how often a rule is right about people whose strength is known.
 * One day differs from another by 4.2 % (Grgic et al. 2020, https://doi.org/10.1186/s40798-020-00260-z), half of it shared with the days around it; the
 * repetitions that each can do with a share of their most differ as Nuzzo et al. found (2024, https://doi.org/10.1007/s40279-023-01937-7). One session in seven
 * is missed, sets are stopped one or two repetitions before the last possible one, and loads go by 2.5 kg.
 */
internal class MadeLifter(private val random: Random, private val plan: Plan, private val timesAWeek: Int) {
    enum class Plan {
        /** Repetitions first, then load: up a step when every set reaches the top of the range, down one when the first falls short of its bottom. */
        DOUBLE_5_TO_8, DOUBLE_6_TO_10, DOUBLE_8_TO_12,

        /** A step more every time that all sets are done, and a tenth less after failing three times. */
        STEPS_OF_5, STEPS_OF_8,

        /** 10, 8 and 5 repetitions by turns. */
        TURNS,

        /** Four weeks of 10, four of 8 and four of 5. */
        BLOCKS,

        /** Every fourth week with a fifth less load. */
        LIGHT_WEEKS,

        /** Another load every time. */
        ANY_LOAD,
    }

    private val normal = random.asJavaRandom()
    private val most = 80 * exp(0.35 * normal.nextGaussian())
    private val curve = (OWN_CURVE * normal.nextGaussian()).coerceIn(-2.5 * OWN_CURVE, 2.5 * OWN_CURVE)
    private val spare = (1.5 + 0.8 * normal.nextGaussian()).coerceIn(0.0, 4.0)

    /** What was done in the [weeks] up to [today], and in sixteen before them. Only in them does strength change, by a share of [gain], the more of it at the beginning the more [soon]. */
    fun days(weeks: Int, gain: Double, today: LocalDate, zone: ZoneId, soon: Boolean = false): List<Day> {
        val end = today.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val times = List((weeks + BEFORE) * timesAWeek) { (it + 0.5) * 7 / timesAWeek + random.nextDouble(-0.8, 0.8) - BEFORE * 7 }.sorted()
        val plan = Planned()
        var good = normal.nextGaussian()
        return times.mapIndexedNotNull { i, at ->
            if (i > 0) exp(-(at - times[i - 1]) / 7).let { good = it * good + sqrt(1 - it * it) * normal.nextGaussian() }
            val done = max(at, 0.0) / (7 * weeks)
            val won = ln(1 + gain) * if (soon) (1 - exp(-done / 0.2)) / (1 - exp(-5.0)) else done
            val strength = most * exp(won + A_DAY * (sqrt(0.5) * normal.nextGaussian() + sqrt(0.5) * good))
            val held = random.nextDouble() >= 0.15
            val sets = plan.session(i, strength, held)
            val start = end - ((7 * weeks - at) * 86_400).toLong()
            if (held) Day(start, sets.mapIndexed { n, (reps, kg) -> Entry(reps, kg, start + 180 * n) }) else null
        }
    }

    private fun worth(reps: Int): Double = StrengthRecords.oneRepMax(1.0, reps) ?: (1 + reps / 30.0)

    /** The most repetitions with [kg] on a day of that [strength]. */
    private fun possible(kg: Double, strength: Double): Int = (1..30).count { kg * worth(it) / (1 + curve * min(it - 1, 19) / 9) <= strength }

    /** The load for [reps] repetitions with some more to spare. */
    private fun load(reps: Int, spare: Double): Double {
        val at = reps + spare
        val low = floor(at).toInt()
        return whole(most * (1 + curve * (reps - 1) / 9) / (worth(low) + (at - low) * (worth(low + 1) - worth(low))))
    }

    private fun whole(kg: Double): Double = max(STEP, round(kg / STEP) * STEP)

    private inner class Planned {
        private val range = when (plan) {
            Plan.DOUBLE_5_TO_8 -> 5..8
            Plan.DOUBLE_6_TO_10 -> 6..10
            else -> 8..12
        }
        private var kg = when (plan) {
            Plan.DOUBLE_5_TO_8 -> load(6, 2.0)
            Plan.DOUBLE_8_TO_12 -> load(10, 2.0)
            Plan.STEPS_OF_5 -> load(5, 2.0)
            else -> load(8, 2.0)
        }
        private val loads = mutableMapOf(10 to load(10, 1.5), 8 to load(8, 1.5), 5 to load(5, 1.5))
        private val failed = mutableMapOf<Int, Int>()
        private var turn = 0

        fun session(i: Int, strength: Double, held: Boolean): List<Pair<Int, Double>> {
            val week = i / timesAWeek
            return when (plan) {
                Plan.DOUBLE_5_TO_8, Plan.DOUBLE_6_TO_10, Plan.DOUBLE_8_TO_12 -> sets(kg, strength) { min(range.last, it - spared()) }.also { sets ->
                    if (held && sets.all { it.first >= range.last }) kg += STEP else if (held && sets[0].first < range.first) kg = max(STEP, kg - STEP)
                }
                Plan.STEPS_OF_5, Plan.STEPS_OF_8 -> steps(if (plan == Plan.STEPS_OF_5) 5 else 8, kg, strength, held, 3, 0.9) { kg = it }
                Plan.TURNS -> listOf(10, 8, 5)[turn % 3].let { reps ->
                    if (held) turn++
                    steps(reps, loads.getValue(reps), strength, held, 2, 0.95) { loads[reps] = it }
                }
                Plan.BLOCKS -> listOf(10, 8, 5)[week / 4 % 3].let { reps ->
                    if (i % timesAWeek == 0 && week % 4 == 0) loads[reps] = whole(0.95 * loads.getValue(reps))
                    sets(loads.getValue(reps), strength) { min(reps, it) }.also { sets ->
                        if (held && i % timesAWeek == timesAWeek - 1 && sets.all { it.first >= reps }) loads[reps] = loads.getValue(reps) + STEP
                    }
                }
                Plan.LIGHT_WEEKS ->
                    if (week % 4 == 3) sets(whole(0.8 * loads.getValue(8)), strength) { min(8, it) } else steps(8, loads.getValue(8), strength, held, 3, 0.95) { loads[8] = it }
                Plan.ANY_LOAD -> sets(whole(most * (1 + curve * 0.8) * random.nextDouble(0.62, 0.85)), strength) { it - spared() }
            }
        }

        private fun spared() = round(spare + normal.nextGaussian()).toInt().coerceIn(0, 5)

        /** Three sets, each with 4 % less left than the one before. */
        private fun sets(kg: Double, strength: Double, done: (Int) -> Int) = List(3) { max(1, done(possible(kg, strength * (1 - 0.04 * it)))) to kg }

        private fun steps(reps: Int, kg: Double, strength: Double, held: Boolean, times: Int, back: Double, next: (Double) -> Unit): List<Pair<Int, Double>> =
            sets(kg, strength) { min(reps, it) }.also { sets ->
                if (held && sets.all { it.first >= reps }) {
                    failed[reps] = 0
                    next(kg + STEP)
                } else if (held) {
                    failed[reps] = failed.getOrDefault(reps, 0) + 1
                    if (failed.getValue(reps) >= times) {
                        failed[reps] = 0
                        next(whole(back * kg))
                    }
                }
            }
    }

    private companion object {
        const val BEFORE = 16
        const val A_DAY = 0.042
        const val STEP = 2.5

        /** How far the share of their most that people lift ten times is from one to another: 2.51 repetitions at 80 %. */
        const val OWN_CURVE = 0.0877
    }
}
