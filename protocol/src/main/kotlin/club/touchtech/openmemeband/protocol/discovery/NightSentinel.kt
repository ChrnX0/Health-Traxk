package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.sqrt

/**
 * Replays the nights already recorded and marks those on which the body looked under strain: resting heart rate
 * and breathing up, HRV and blood oxygen down, taken together. Each night is judged only by the nights before
 * it, so an alert here is one the app would really have given that morning, and no later night takes it back.
 * It names no cause: illness, alcohol, heat and a hard day look alike, which is why the user is asked which
 * alerts had a reason ([justified]). How it was chosen, on the nights of 33 people: docs/motor-de-descobertas.md.
 */
public object NightSentinel {
    /** One signal that moved towards strain by [deviations] spreads of the user's own nights. */
    public data class Signal(val metric: NightMetric, val value: Double, val usual: Estimate, val deviations: Double)

    /** The night that ended on [day] as its own morning saw it: how far off its signals were together, and those that moved, the furthest first. */
    public data class Night(val day: Long, val strain: Double, val signals: List<Signal>)

    /** One night past the [LIMIT], or two in a row that are past it together, and those right after that hadn't settled yet. */
    public data class Alert(
        val nights: List<Night>,
        /** The morning that could first tell it: the second one when it took two nights. */
        val told: Long,
    ) {
        val from: Long get() = nights.first().day
        val to: Long get() = nights.last().day

        /** The night furthest off. */
        val worst: Night get() = nights.maxBy { it.strain }
    }

    public data class Result(
        val alerts: List<Alert>,
        /** Nights with any reading, and those with two signals and enough nights before them for both. */
        val nights: Int,
        val checked: Int,
        /** Nights with a usable reading, per signal. */
        val coverage: Map<NightMetric, Int>,
    )

    /** One signal alone moves for too many reasons. */
    public const val MIN_SIGNALS: Int = 2

    /** Nights of a signal before the one that is judged. With fewer, real nights were told about as often for being too good as for being under strain. */
    public const val MIN_BEFORE: Int = 14

    /**
     * Days back a night is compared with: more than the [PersonalRange.WINDOW_DAYS] of what is usual, because an alarm hangs on
     * the rarest nights and needs a steadier middle.
     */
    private const val MEMORY_DAYS = 60

    /** Days back that [morning] needs to know of: those that its night is compared with, for a stretch of up to a month. */
    public const val MORNING_DAYS: Int = MEMORY_DAYS + 30

    /**
     * How far off, in spreads, a night has to be, or two in a row together. The nights that a lower one adds were no longer
     * warmer than any other on a sensor that this account doesn't see, the skin's temperature.
     */
    private const val LIMIT = 3.0

    private const val LISTED_FROM = 1.0

    /** An alert already given goes on until a night is under this: the third day of a cold needs less proof. */
    private const val OVER_BELOW = 2.0

    /** [history] has one list per signal; those that say nothing about strain are ignored. No night is compared with the [unusual] days. */
    public fun replay(history: Map<NightMetric, List<Reading>>, unusual: Set<Long> = emptySet()): Result {
        val usable = history.filterKeys { it.strain != 0 }.mapValues { (_, nights) -> nights.usable() }
        val byDay = sortedMapOf<Long, MutableList<Pair<NightMetric, Reading>>>()
        usable.forEach { (metric, nights) -> nights.forEach { byDay.getOrPut(it.day) { mutableListOf() }.add(metric to it) } }
        val judged = byDay.mapNotNull { (day, readings) ->
            val signals = readings.mapNotNull { (metric, reading) ->
                val nights = usable.getValue(metric)
                val before = PersonalRange.within(MEMORY_DAYS, metric, nights, day, reading.source, unusual)
                val range = before.takeIf { it.size >= MIN_BEFORE }?.let { PersonalRange.of(metric, it) } ?: return@mapNotNull null
                // The number told beside the reading is the one every screen has for that morning.
                val usual = PersonalRange.before(metric, nights, day, reading.source, unusual) ?: range
                Signal(metric, reading.value, usual.typical, metric.strain * range.deviation(reading.value))
            }
            if (signals.size < MIN_SIGNALS) null else Night(day, strain(signals), signals.filter { it.deviations >= LISTED_FROM }.sortedByDescending { it.deviations })
        }
        val alerts = mutableListOf<Alert>()
        judged.forEachIndexed { i, night ->
            val open = alerts.lastOrNull()?.takeIf { it.to == night.day - 1 }
            val eve = judged.getOrNull(i - 1)?.takeIf { it.day == night.day - 1 }
            when {
                open != null -> if (night.strain >= OVER_BELOW) alerts[alerts.lastIndex] = open.copy(nights = open.nights + night)
                night.strain >= LIMIT -> alerts += Alert(listOf(night), night.day)
                eve != null && inARow(eve.strain, night.strain) >= LIMIT -> alerts += Alert(listOf(eve, night), night.day)
            }
        }
        return Result(alerts, byDay.size, judged.size, usable.mapValues { it.value.size })
    }

    /** The warning to give on the morning of [today], whose night is its last: only on the first one that can tell of a stretch, so one cold warns once. */
    public fun morning(result: Result, today: Long): Alert? = result.alerts.lastOrNull()?.takeIf { it.told == today }

    /** How far off all of the [signals] are together. The more two of them go along with one another, the less the second one adds. */
    private fun strain(signals: List<Signal>): Double {
        val along = signals.indices.sumOf { i -> (0 until i).sumOf { j -> along(signals[i].metric, signals[j].metric) } }
        return signals.sumOf { it.deviations } / sqrt(signals.size + 2 * along)
    }

    /** The same for two nights in a row, the second of which goes along with the first anyway. */
    private fun inARow(first: Double, second: Double): Double = (first + second) / sqrt(2 * (1 + PersonalRange.CARRY))

    /** How much two signals go along with one another from night to night, as in the real nights. Blood oxygen goes its own way. */
    private fun along(one: NightMetric, other: NightMetric): Double = when (setOf(one, other)) {
        setOf(NightMetric.RESTING_HR, NightMetric.HRV) -> 0.7
        setOf(NightMetric.RESTING_HR, NightMetric.BREATHING) -> 0.45
        setOf(NightMetric.HRV, NightMetric.BREATHING) -> 0.25
        else -> 0.0
    }

    /** Which alerts had a reason, by their first day: as the user answered, and always when they marked a day of it as [unusual]. */
    public fun reasons(alerts: List<Alert>, answers: Map<Long, Boolean>, unusual: Set<Long>): Map<Long, Boolean> =
        answers + alerts.filter { alert -> (alert.from..alert.to).any { it in unusual } }.associate { it.from to true }

    /** Of the alerts the user answered ([hadReason] by the alert's first day), the percentage that had a reason. */
    public fun justified(alerts: List<Alert>, hadReason: Map<Long, Boolean>): Estimate? {
        val answers = alerts.mapNotNull { hadReason[it.from] }
        return if (answers.isEmpty()) null else share(answers.count { it }, answers.size)
    }
}
