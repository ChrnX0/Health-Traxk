package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.quantile
import kotlin.math.roundToInt

/**
 * The effort of a whole day, not only of its workouts: minutes in each of the five heart-rate zones, times
 * 1 to 5. That is Edwards' summated-zones training impulse (Edwards 1993, The Heart Rate Monitor Book), made
 * for workouts; adding up a whole day with it is this app's extension.
 *
 * Time nobody measured adds nothing and is reported in [quality], so a sparse day reads as unknown and not as
 * easy. Below zone 1 the effort is zero.
 */
public data class DayEffort(
    public val points: Int,
    /** Seconds in each zone, zone 1 first. */
    public val zoneSeconds: List<Int>,
    public val measuredSeconds: Int,
    public val quality: MetricQuality,
) {
    public data class Reading(public val time: Long, public val heartRate: Int)

    /** Today's effort to aim for, between [low] and [high] points; both come from [days] days of the user's own. */
    public data class Target(public val low: Int, public val high: Int, public val level: Readiness.Level?, public val days: Int)

    public enum class Progress { BELOW, WITHIN, ABOVE }

    public companion object {
        /** A reading speaks for this long on each side at most: the band may measure only every ten minutes. */
        public const val HOLD_SECONDS: Long = 300

        /**
         * A finished day can be compared with others from this many measured seconds: the ten hours of wear
         * that make a valid day in accelerometer surveys (Troiano et al. 2008, Med Sci Sports Exerc 40:181).
         */
        public const val VALID_DAY_SECONDS: Int = 10 * 3600

        /** Days back the target looks at, and how many of them have to be valid. */
        public const val TARGET_DAYS: Int = 28
        public const val MIN_TARGET_DAYS: Int = 14

        /**
         * The effort from [from] until [to]. [readings] may mix the all-day minutes with a workout's denser
         * samples: each one counts until halfway to its neighbours, so nothing is counted twice. [limits] is
         * where each zone starts in bpm ([SportZones.fromMax] or the user's own). Null when they are no zones.
         */
        public fun of(readings: List<Reading>, limits: List<Int>, from: Long, to: Long): DayEffort? {
            if (!SportZones.valid(limits) || to <= from) return null
            val sorted = readings.filter { it.time in from until to && it.heartRate in 25..250 }.sortedBy { it.time }.distinctBy { it.time }
            // In half seconds, so that halfway between two readings is exact.
            val halves = LongArray(limits.size)
            var measured = 0L
            sorted.forEachIndexed { i, r ->
                val back = minOf(sorted.getOrNull(i - 1)?.let { r.time - it.time } ?: Long.MAX_VALUE, 2 * HOLD_SECONDS, 2 * (r.time - from))
                val ahead = minOf(sorted.getOrNull(i + 1)?.let { it.time - r.time } ?: Long.MAX_VALUE, 2 * HOLD_SECONDS, 2 * (to - r.time))
                measured += back + ahead
                val zone = limits.indexOfLast { r.heartRate >= it }
                if (zone >= 0) halves[zone] += back + ahead
            }
            val points = halves.withIndex().sumOf { (i, h) -> h / 120.0 * (i + 1) }
            return DayEffort(
                points.roundToInt(),
                halves.map { (it / 2).toInt() },
                (measured / 2).toInt(),
                MetricQuality.of((measured * 50 / (to - from)).toInt(), sorted.size, minimum = 3),
            )
        }

        /**
         * What to aim for today, from the user's own last [TARGET_DAYS] valid days ([past], today left out):
         * the easier part of them when readiness says take it easy, the middle when steady, the harder part
         * when ready. Lowering the load on a morning of low HRV is what HRV-guided training does (Kiviniemi et
         * al. 2007, https://doi.org/10.1007/s00421-007-0552-2); the shares are this app's choice. It never
         * asks for more than the user already does, and doesn't use the acute:chronic ratio, since
         * no evidence supports steering training by it (Impellizzeri et al. 2020, https://doi.org/10.1123/ijspp.2019-0864).
         *
         * Without a [level] the range is the middle half of those days. Null with fewer than [MIN_TARGET_DAYS].
         */
        public fun target(past: List<DayEffort>, level: Readiness.Level?): Target? {
            val valid = past.takeLast(TARGET_DAYS).filter { it.measuredSeconds >= VALID_DAY_SECONDS }.map { it.points.toDouble() }
            if (valid.size < MIN_TARGET_DAYS) return null
            val sorted = valid.toDoubleArray().apply { sort() }
            val (low, high) = when (level) {
                Readiness.Level.TAKE_IT_EASY -> 0.0 to 0.4
                Readiness.Level.STEADY -> 0.3 to 0.7
                Readiness.Level.READY -> 0.5 to 0.9
                null -> 0.25 to 0.75
            }
            // An easy day has no minimum: resting is always within it.
            val from = if (level == Readiness.Level.TAKE_IT_EASY) 0 else quantile(sorted, low).roundToInt()
            return Target(from, quantile(sorted, high).roundToInt(), level, valid.size)
        }

        public fun progress(points: Int, target: Target): Progress = when {
            points < target.low -> Progress.BELOW
            points > target.high -> Progress.ABOVE
            else -> Progress.WITHIN
        }
    }
}
