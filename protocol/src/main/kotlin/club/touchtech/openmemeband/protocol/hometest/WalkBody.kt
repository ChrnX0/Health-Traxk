package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.activity.RealtimeStats

/** What the band told while somebody walked: the pulse, and the steps of the day so far. A message comes every few seconds. */
public class WalkBody {
    public data class Told(
        /** The pulse just before the start, at the end, and the highest between them. */
        public val before: Int?,
        public val end: Int?,
        public val highest: Int?,
        /** How far it fell in the first minute after the end. */
        public val drop: HeartRateRecovery.Drop?,
        public val steps: Int?,
    ) {
        public val rise: Int? get() = if (before != null && end != null) end - before else null
    }

    private val pulses = mutableListOf<Pair<Long, Int>>()
    private val totals = mutableListOf<Pair<Long, Int>>()

    /** Later than all before. */
    public fun add(ms: Long, stats: RealtimeStats) {
        stats.heartRate?.takeIf { it > 0 }?.let { pulses += ms to it }
        stats.steps?.let { totals += ms to it }
    }

    public fun told(fromMs: Long, toMs: Long): Told {
        fun pulse(from: Long, to: Long) = pulses.filter { it.first in from..to }.map { it.second }
        val seconds = HeartRates(LongArray(pulses.size) { pulses[it].first / 1000 }, IntArray(pulses.size) { pulses[it].second })
        return Told(
            // One odd reading among them is none.
            before = pulse(fromMs - BEFORE_MS, fromMs).sorted().let { it.getOrNull(it.size / 2) },
            end = pulse(toMs - END_MS, toMs).lastOrNull(),
            highest = pulse(fromMs, toMs).maxOrNull(),
            drop = HeartRateRecovery.of(seconds, HeartRates(LongArray(0), IntArray(0)), toMs / 1000)?.oneMinute,
            steps = steps(fromMs, toMs),
        )
    }

    private fun steps(fromMs: Long, toMs: Long): Int? {
        val from = total(fromMs) ?: return null
        val to = total(toMs) ?: return null
        // The band begins anew at midnight.
        if (totals.filter { it.first in fromMs..toMs }.zipWithNext().any { (a, b) -> b.second < a.second }) return null
        return (to - from).toInt().takeIf { it > 0 }
    }

    /** The steps of the day at a moment between two messages, as if they had been walked evenly. */
    private fun total(ms: Long): Double? {
        val before = totals.lastOrNull { it.first <= ms } ?: return null
        val after = totals.firstOrNull { it.first >= ms } ?: return null
        if (after.first - before.first > APART_MS) return null
        if (after.first == before.first) return before.second.toDouble()
        return before.second + (after.second - before.second) * (ms - before.first).toDouble() / (after.first - before.first)
    }

    private companion object {
        const val BEFORE_MS = 60_000L
        const val END_MS = 20_000L
        const val APART_MS = 20_000L
    }
}
