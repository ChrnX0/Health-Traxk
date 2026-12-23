package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.quantile
import kotlin.math.roundToInt

/** All the sleep of one waking day, naps included. A day the band didn't record is left out, never zero. */
public data class SleptDay(
    public val day: Long,
    public val minutes: Int,
    /** A day without work or school the morning it ends; null when that is unknown. */
    public val free: Boolean? = null,
)

/**
 * How much sleep to count on, from the user's own nights instead of a flat eight hours.
 *
 * It is the median of the last [LOOK_BACK_DAYS] days, but what someone sleeps is not what they need: with
 * nine nights of free sleep in a laboratory, young men settled about an hour above their habit (Kitamura et
 * al. 2016, https://doi.org/10.1038/srep35812). So a habit under seven hours is raised to the seven or more
 * that adults are advised to sleep (Watson et al. 2015, https://doi.org/10.5665/sleep.4716), and [basis] says
 * so. A band can't measure the need itself; the screen must call this an estimate.
 */
public data class SleepNeed(
    public val minutes: Int,
    public val basis: Basis,
    /** The plain median, before any limit. */
    public val habitMinutes: Int,
    /**
     * How much longer the median free day is than the median working day. Longer sleep once it is allowed
     * went with a larger hidden debt in the same study, so a large value hints that the habit falls short.
     * Null without [MIN_REBOUND_DAYS] of each.
     */
    public val freeDayExtraMinutes: Int?,
    public val quality: MetricQuality,
) {
    public enum class Basis {
        HABIT,

        /** The habit is under [FLOOR_MINUTES], so that is used. */
        RAISED,

        /** The habit is over [CEILING_MINUTES], so that is used. */
        LOWERED,
    }

    public companion object {
        public const val LOOK_BACK_DAYS: Int = 90
        public const val MIN_DAYS: Int = 14
        public const val FLOOR_MINUTES: Int = 7 * 60

        /** Above this a long habit is as likely to be recovery or illness as need. This app's choice. */
        public const val CEILING_MINUTES: Int = 9 * 60 + 30
        public const val MIN_REBOUND_DAYS: Int = 6

        /** The need as seen on [today], from the days up to and including it. Null with fewer than [MIN_DAYS]. */
        public fun of(days: List<SleptDay>, today: Long): SleepNeed? {
            val recent = known(days, today, LOOK_BACK_DAYS)
            if (recent.size < MIN_DAYS) return null
            val habit = median(recent.map { it.minutes })
            val free = recent.filter { it.free == true }.map { it.minutes }
            val working = recent.filter { it.free == false }.map { it.minutes }
            val basis = when {
                habit < FLOOR_MINUTES -> Basis.RAISED
                habit > CEILING_MINUTES -> Basis.LOWERED
                else -> Basis.HABIT
            }
            return SleepNeed(
                habit.coerceIn(FLOOR_MINUTES, CEILING_MINUTES),
                basis,
                habit,
                if (free.size >= MIN_REBOUND_DAYS && working.size >= MIN_REBOUND_DAYS) median(free) - median(working) else null,
                MetricQuality.ofDays(recent.size, minOf(LOOK_BACK_DAYS, 28), MIN_DAYS),
            )
        }

        internal fun known(days: List<SleptDay>, today: Long, back: Int): List<SleptDay> =
            days.filter { it.minutes > 0 && it.day <= today && it.day > today - back }.sortedBy { it.day }.distinctBy { it.day }

        private fun median(values: List<Int>): Int =
            quantile(values.map { it.toDouble() }.toDoubleArray().apply { sort() }, 0.5).roundToInt()
    }
}

/**
 * Sleep missed over the last [DAYS] days against [SleepNeed]. In a controlled study, lapses of attention grew
 * almost in a straight line with the sleep lost over 14 days, while the people themselves hardly noticed (Van
 * Dongen et al. 2003, https://doi.org/10.1093/sleep/26.2.117). So this is a plain sum, longer nights paying
 * back shorter ones, and no weights whose values nobody has shown to be right for one person.
 */
public data class SleepDebt(
    /** Minutes missed over the known days. Zero when they add up to enough. */
    public val minutes: Int,
    /** Need minus sleep on an average day; negative when sleeping more than the need. */
    public val perDayMinutes: Int,
    /** Each of the [DAYS] days, oldest first: need minus sleep, or null when it wasn't recorded. */
    public val days: List<Int?>,
    public val quality: MetricQuality,
) {
    public companion object {
        public const val DAYS: Int = 14

        /** With fewer known days the sum says more about the gaps than about the sleep. */
        public const val MIN_DAYS: Int = 10

        /** Null with fewer than [MIN_DAYS] of the last [DAYS] days recorded. Unknown days are not filled in. */
        public fun of(days: List<SleptDay>, need: SleepNeed, today: Long): SleepDebt? {
            val known = SleepNeed.known(days, today, DAYS).associate { it.day to need.minutes - it.minutes }
            if (known.size < MIN_DAYS) return null
            val total = known.values.sum()
            return SleepDebt(
                maxOf(0, total),
                (total.toDouble() / known.size).roundToInt(),
                List(DAYS) { known[today - DAYS + 1 + it] },
                MetricQuality.ofDays(known.size, DAYS, MIN_DAYS),
            )
        }
    }
}
