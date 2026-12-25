package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.BandUse.Charge
import club.touchtech.openmemeband.protocol.activity.BandUse.Power
import club.touchtech.openmemeband.protocol.activity.WearLog.Entry
import club.touchtech.openmemeband.protocol.activity.WearLog.Event
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line

/** Why nothing was read for a while, by what the bands noted of themselves: see [BandUse]. */
public object MissingReadings {
    public enum class Why { OFF_WRIST, CHARGING, TURNED_OFF, BATTERY_EMPTY }

    /** In Unix seconds. [charge] is the one made meanwhile, if any. */
    public data class Stretch(val start: Long, val end: Long, val why: Why, val charge: Charge? = null)

    /** A time in which a band couldn't read. It was over by [end], but that is when it ended only if the band [noted] it. */
    private class Away(val start: Long, val end: Long, val noted: Boolean, val why: Why)

    /**
     * When nothing could be read in [from] until [to], oldest first. Each of [bands] has the changes that one of them noted, from long before
     * [from] until long after [to]. [read] finds the first reading of any band from one moment until another.
     *
     * A band speaks only for the time in which no other was worn and no reading came: it may have been in a drawer all along. What hasn't
     * ended yet may just wait for the next sync, so it isn't told.
     */
    public fun stretches(bands: List<List<Line>>, from: Long, to: Long, read: (from: Long, until: Long) -> Long?): List<Stretch> {
        val worn = bands.map { BandUse.worn(it) }
        return bands.flatMapIndexed { i, lines ->
            val others = worn.filterIndexed { other, _ -> other != i }
            val charges = BandUse.charges(lines)
            away(lines, worn[i]).mapNotNull { away ->
                if (away.start >= to || away.end <= from || others.any { it.wornAt(away.start) }) return@mapNotNull null
                val back = minOf(away.end, others.mapNotNull { it.putOnAfter(away.start) }.minOrNull() ?: Long.MAX_VALUE)
                val end = read(away.start + LATE_S, back) ?: back.takeIf { away.noted || it < away.end } ?: return@mapNotNull null
                told(maxOf(away.start, from), minOf(end, to), away.why, charges)
            }
        }.sortedBy { it.start }
    }

    /**
     * Which of [stretches] explains that the night which went past [midnight] has no sleep: one that took half of the six hours after it, at
     * least. With less than that the band was worn long enough to record some, which may just wait for the next sync.
     */
    public fun ofNight(stretches: List<Stretch>, midnight: Long): Stretch? =
        stretches.map { it to minOf(it.end, midnight + NIGHT_S) - maxOf(it.start, midnight) }.filter { (_, taken) -> taken * 2 >= NIGHT_S }.maxByOrNull { it.second }?.first

    /**
     * Those of [stretches] with some of an hour in which nothing was [read]. What comes once in an hour misses nothing of a time off the
     * wrist when one came before it and one after. [hourOf] tells which hour a moment is in.
     */
    public fun inEmptyHours(stretches: List<Stretch>, read: Set<Int>, hourOf: (Long) -> Int): List<Stretch> =
        stretches.filter { one -> (hourOf(one.start)..hourOf(one.end - 1)).any { it !in read } }

    /** Whether [stretches] of a time of [seconds] took half of it, at least. That nothing was read in it isn't waiting for a sync then. */
    public fun explain(stretches: List<Stretch>, seconds: Long): Boolean = stretches.sumOf { it.end - it.start } * 2 >= seconds

    /** What took most of the time from [start] to [end], if any of [stretches] took some of it. */
    public fun mostOf(stretches: List<Stretch>, start: Long, end: Long): Why? = stretches
        .groupingBy { it.why }.fold(0L) { sum, one -> sum + (minOf(one.end, end) - maxOf(one.start, start)).coerceAtLeast(0) }
        .filterValues { it > 0 }.maxByOrNull { it.value }?.key

    private fun away(lines: List<Line>, worn: List<Entry>): List<Away> {
        val dark = BandUse.power(lines).filter { it.power != Power.RESTART }
        val off = worn.mapIndexedNotNull { i, entry ->
            if (entry.event != Event.OFF) return@mapIndexedNotNull null
            // It is still off the wrist after a restart. Taken off once more, it was put on at some moment in between: that note was lost.
            val next = worn.drop(i + 1).firstOrNull { then -> then.event != Event.UNKNOWN || dark.any { it.at == then.at } }
            Away(entry.at, next?.at ?: Long.MAX_VALUE, noted = next != null && next.event != Event.OFF, Why.OFF_WRIST)
        }
        return off + dark.map { event ->
            val next = lines.filter { it.at > event.at }.minOfOrNull { it.at }
            Away(event.at, next ?: Long.MAX_VALUE, noted = next != null, if (event.power == Power.EMPTY) Why.BATTERY_EMPTY else Why.TURNED_OFF)
        }
    }

    private fun told(start: Long, end: Long, why: Why, charges: List<Charge>): Stretch? {
        if (end - start < SHORTEST_S) return null
        fun inside(charge: Charge) = minOf(charge.end, end) - maxOf(charge.start, start)
        val charge = charges.filter { inside(it) > 0 }.maxByOrNull(::inside)
        val charging = why == Why.OFF_WRIST && charge != null && inside(charge) * 2 >= end - start
        return Stretch(start, end, if (charging) Why.CHARGING else why, charge)
    }

    private fun List<Entry>.wornAt(at: Long) = lastOrNull { it.at <= at }?.event == Event.ON

    private fun List<Entry>.putOnAfter(at: Long) = firstOrNull { it.at > at && it.event == Event.ON }?.at

    /** A reading stands at the start of its minute, and one that was under way when the band came off still counts. */
    private const val LATE_S = 120L

    /** Taken off for less than that, nobody asks why. */
    private const val SHORTEST_S = 600L

    /** Whenever somebody goes to bed, they sleep through most of these hours after midnight. */
    private const val NIGHT_S = 6 * 3_600L
}
