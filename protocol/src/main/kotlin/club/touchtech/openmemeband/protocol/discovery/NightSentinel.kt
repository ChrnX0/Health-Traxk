package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Replays the nights already recorded and marks those on which the body looked under strain: resting heart rate
 * and breathing up, HRV and blood oxygen down, taken together. Each night is judged only by the nights before
 * it, so an alert here is one the app would really have given that morning. It names no cause: illness, alcohol,
 * heat and a hard day look alike, which is why the user is asked which alerts had a reason ([justified]).
 */
public object NightSentinel {
    /** One signal that moved towards strain by [deviations] spreads of the user's own nights. */
    public data class Signal(val metric: NightMetric, val value: Double, val usual: Estimate, val deviations: Double)

    /** One night past the limit and those right after it that hadn't settled yet. [strain] and [signals] are those of the worst night, largest first. */
    public data class Alert(val from: Long, val to: Long, val strain: Double, val signals: List<Signal>)

    public data class Result(
        val alerts: List<Alert>,
        /** The strain a night had to pass, in spreads. */
        val limit: Double,
        /** Nights with any reading, and those with two signals and a baseline for both. */
        val nights: Int,
        val checked: Int,
        /** Nights with a usable reading, per signal. */
        val coverage: Map<NightMetric, Int>,
    )

    /** One signal alone moves for too many reasons. */
    public const val MIN_SIGNALS: Int = 2

    /**
     * Days back a night is compared with: more than the [PersonalRange.WINDOW_DAYS] of what is usual, because an alarm hangs on
     * the rarest nights and needs a steadier middle. In made-up nights it finds 80% of the strong illnesses, against 74% with fewer days.
     */
    private const val MEMORY_DAYS = 60

    /** Signals of one body move together. Assumed, a little above what is usual, so that it errs to silence. */
    private const val TOGETHER = 0.6

    private const val LISTED_FROM = 1.0

    /** An alert already given goes on until a night is under this: the third day of a cold needs less proof. */
    private const val OVER_BELOW = 2.0

    /** [history] has one list per signal; those that say nothing about strain are ignored. No night is compared with the [unusual] days. */
    public fun replay(history: Map<NightMetric, List<Reading>>, limit: Double? = null, unusual: Set<Long> = emptySet()): Result {
        val usable = history.filterKeys { it.strain != 0 }.mapValues { (_, nights) -> nights.usable().sortedBy { it.day } }
        val byDay = sortedMapOf<Long, MutableList<Pair<NightMetric, Reading>>>()
        usable.forEach { (metric, nights) -> nights.forEach { byDay.getOrPut(it.day) { mutableListOf() }.add(metric to it) } }
        val judged = byDay.mapNotNull { (day, readings) ->
            val signals = readings.mapNotNull { (metric, reading) ->
                val nights = usable.getValue(metric)
                val range = PersonalRange.of(metric, PersonalRange.within(MEMORY_DAYS, metric, nights, day, reading.source, unusual)) ?: return@mapNotNull null
                // The number told beside the reading is the one every screen has for that morning.
                val usual = PersonalRange.before(metric, nights, day, reading.source, unusual) ?: range
                Signal(metric, reading.value, usual.typical, metric.strain * range.deviation(reading.value))
            }
            if (signals.size < MIN_SIGNALS) null else Alert(day, day, strain(signals), signals)
        }
        val needed = limit ?: limitFor(judged.size)
        val alerts = mutableListOf<Alert>()
        for (night in judged) {
            val goesOn = alerts.isNotEmpty() && night.from - alerts.last().to == 1L
            if (night.strain < if (goesOn) minOf(needed, OVER_BELOW) else needed) continue
            val worst = night.copy(signals = night.signals.filter { it.deviations >= LISTED_FROM }.sortedByDescending { it.deviations })
            if (!goesOn) {
                alerts += worst
            } else {
                val last = alerts.last()
                alerts[alerts.lastIndex] = (if (worst.strain > last.strain) worst else last).copy(from = last.from, to = night.to)
            }
        }
        return Result(alerts, needed, byDay.size, judged.size, usable.mapValues { it.value.size })
    }

    /** Nights of proof before a warning may come in the morning. */
    public const val LIVE_NIGHTS: Int = 60

    /** Whether the user's own past says a morning warning would be worth the fright. */
    public enum class Live { TOO_FEW_NIGHTS, UNANSWERED, MOSTLY_WRONG, READY }

    public fun live(result: Result, hadReason: Map<Long, Boolean>): Live {
        val answers = result.alerts.mapNotNull { hadReason[it.from] }
        return when {
            result.checked < LIVE_NIGHTS -> Live.TOO_FEW_NIGHTS
            answers.size < result.alerts.size -> Live.UNANSWERED
            answers.isNotEmpty() && answers.count { it } * 2 < answers.size -> Live.MOSTLY_WRONG
            else -> Live.READY
        }
    }

    /** The warning to give on the morning of [today]: only for a stretch that starts with that night, so one cold warns once. */
    public fun morning(result: Result, hadReason: Map<Long, Boolean>, today: Long): Alert? {
        val alert = result.alerts.lastOrNull()?.takeIf { it.from == today } ?: return null
        return alert.takeIf { live(result.copy(alerts = result.alerts - it), hadReason) == Live.READY }
    }

    private fun strain(signals: List<Signal>): Double {
        val n = signals.size
        return signals.sumOf { it.deviations } / sqrt(n + n * (n - 1) * TOGETHER)
    }

    /**
     * The limit that keeps a whole history of [nights] ordinary nights silent at least 95% of the time. The more
     * nights are looked at, the more one of them stands out by luck, so it rises with their number. Fitted to simulated nights whose signals moved together at 0.7.
     */
    public fun limitFor(nights: Int): Double = 2.45 + 0.28 * ln(maxOf(nights, 1).toDouble())

    /** Which alerts had a reason, by their first day: as the user answered, and always when they marked a day of it as [unusual]. */
    public fun reasons(alerts: List<Alert>, answers: Map<Long, Boolean>, unusual: Set<Long>): Map<Long, Boolean> =
        answers + alerts.filter { alert -> (alert.from..alert.to).any { it in unusual } }.associate { it.from to true }

    /** Of the alerts the user answered ([hadReason] by the alert's first day), the percentage that had a reason. */
    public fun justified(alerts: List<Alert>, hadReason: Map<Long, Boolean>): Estimate? {
        val answers = alerts.mapNotNull { hadReason[it.from] }
        return if (answers.isEmpty()) null else share(answers.count { it }, answers.size)
    }
}
