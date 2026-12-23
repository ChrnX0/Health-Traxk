package club.touchtech.openmemeband.protocol.activity

import kotlin.math.exp

/**
 * Fitness, fatigue and form from daily training load: Banister's impulse-response model
 * (Banister et al. 1975; Morton, Fitz-Clarke & Banister 1990) in its usual form, two exponentially
 * weighted averages of the day's load. Fitness looks back about [FITNESS_DAYS] days, fatigue about
 * [FATIGUE_DAYS]; form is fitness minus fatigue. See docs/protocol/spec-hrv-vo2-load.md §8.3.
 */
public object FitnessFatigue {
    public const val FITNESS_DAYS: Int = 42
    public const val FATIGUE_DAYS: Int = 7

    /** Fitness needs about this many days of history before it means much. */
    public const val SETTLED_DAYS: Int = FITNESS_DAYS

    /** The state at the end of a day. */
    public data class Day(val fitness: Double, val fatigue: Double) {
        val form: Double get() = fitness - fatigue
    }

    /**
     * One [Day] per load, in order: [loads] are whole days from the first day there's data for, with 0 for
     * rest days and null for days nothing was read. Each average is over the days known so far: what came
     * before them isn't known, and starting from 0 would make steady training look like a sudden jump for
     * months. A day without readings changes neither average; it isn't rest.
     */
    public fun series(loads: List<Int?>): List<Day> {
        val fitness = KnownAverage(FITNESS_DAYS)
        val fatigue = KnownAverage(FATIGUE_DAYS)
        return loads.map { Day(fitness.add(it), fatigue.add(it)) }
    }

    /** An exponentially weighted average divided by the weight of the days that were known. */
    private class KnownAverage(days: Int) {
        private val keep = exp(-1.0 / days)
        private var sum = 0.0
        private var weight = 0.0

        fun add(load: Int?): Double {
            sum *= keep
            weight *= keep
            if (load != null) {
                sum += load * (1 - keep)
                weight += 1 - keep
            }
            return if (weight > 0) sum / weight else 0.0
        }
    }

    public enum class Zone { FRESH_DETRAINING, FRESH, NEUTRAL, BUILDING, OVERREACHING }

    /**
     * Where [form] sits as a share of [fitness], so it doesn't depend on how big the band's load
     * numbers run. The edges (+20 %, +5 %, −10 %, −30 %) are the zones commonly used with this
     * model (e.g. intervals.icu's form chart). Null when there's no fitness to compare with.
     */
    public fun zone(fitness: Double, form: Double): Zone? {
        if (fitness < 1.0) return null
        val share = form / fitness
        return when {
            share > 0.20 -> Zone.FRESH_DETRAINING
            share > 0.05 -> Zone.FRESH
            share >= -0.10 -> Zone.NEUTRAL
            share >= -0.30 -> Zone.BUILDING
            else -> Zone.OVERREACHING
        }
    }
}
