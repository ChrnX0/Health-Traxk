package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * The past nights that looked most like this one, and the diary tags they share more often than nights usually
 * do. "Nights like this tend to have wine in the diary" is what it can say; that wine caused it, it can't.
 */
public object NightSignature {
    /** [tags] says of each thing somebody told of whether the night had it. What isn't there is unknown, not "without". */
    public data class Night(val day: Long, val values: Map<NightMetric, Double>, val tags: Map<String, Boolean>)

    /** [distance] is in spreads of the user's own nights, averaged over the signals both nights have. */
    public data class Similar(val day: Long, val distance: Double)

    public data class Tag(
        val tag: String,
        /** Share of the most similar nights that have the tag, in percent. */
        val percent: Estimate,
        /** Share of all the nights known to have it or not that have it, and how many nights that is. */
        val usualPercent: Double,
        val usualNights: Int,
        /** More often than luck would explain, counting how many tags were looked at. */
        val standsOut: Boolean,
    )

    /** [similar] nearest first. [nights] is how many were compared. No tag standing out means "I don't know". */
    public data class Result(val similar: List<Similar>, val tags: List<Tag>, val nights: Int)

    public const val NEIGHBOURS: Int = 10
    public const val MIN_NIGHTS: Int = 20
    public const val MIN_TAG_NIGHTS: Int = 5

    /** Two nights can agree on one or two signals by chance. */
    public const val MIN_SIGNALS: Int = 3
    private const val CHANCE = 0.05

    /** Null when [night] or the [history] (which may contain it) has too little to compare. */
    public fun of(night: Night, history: List<Night>): Result? {
        val others = history.filter { it.day != night.day }
        val ranges = NightMetric.entries.mapNotNull { metric ->
            PersonalRange.of(metric, others.mapNotNull { n -> n.values[metric]?.let { Reading(n.day, it) } })
        }
        fun place(n: Night): Map<NightMetric, Double> = buildMap {
            for (range in ranges) n.values[range.metric]?.takeIf { it.isFinite() && it > 0 }?.let { put(range.metric, range.deviation(it)) }
        }
        val here = place(night)
        val compared = others.mapNotNull { other ->
            val there = place(other)
            val shared = here.keys intersect there.keys
            if (shared.size < MIN_SIGNALS) return@mapNotNull null
            other to sqrt(shared.sumOf { (here.getValue(it) - there.getValue(it)).let { d -> d * d } } / shared.size)
        }.sortedWith(compareBy({ it.second }, { it.first.day }))
        if (compared.size < MIN_NIGHTS) return null
        return Result(
            compared.take(NEIGHBOURS).map { (n, distance) -> Similar(n.day, distance) },
            tags(compared.map { it.first.tags }),
            compared.size,
        )
    }

    /** [nearestFirst] is what somebody told of each night. A tag goes by the nights that it was told of. */
    private fun tags(nearestFirst: List<Map<String, Boolean>>): List<Tag> {
        val known = nearestFirst.flatMapTo(HashSet()) { it.keys }.associateWith { tag -> nearestFirst.mapNotNull { it[tag] } }
            .filterValues { nights -> nights.size >= MIN_NIGHTS && nights.count { it } >= MIN_TAG_NIGHTS }
        return known.map { (tag, nights) ->
            val near = nights.take(NEIGHBOURS)
            val hits = near.count { it }
            val total = nights.count { it }
            Tag(
                tag, share(hits, near.size), 100.0 * total / nights.size, nights.size,
                standsOut = byLuck(hits, near.size, total, nights.size) * known.size <= CHANCE,
            )
        }.sortedWith(compareByDescending<Tag> { it.standsOut }.thenByDescending { it.percent.value - it.usualPercent }.thenBy { it.tag })
    }

    /** Chance that [drawn] nights picked blindly out of [all] hold at least [hits] of the [tagged] ones. */
    private fun byLuck(hits: Int, drawn: Int, tagged: Int, all: Int): Double {
        val logs = DoubleArray(all + 1)
        for (i in 1..all) logs[i] = logs[i - 1] + ln(i.toDouble())
        fun ways(n: Int, k: Int) = logs[n] - logs[k] - logs[n - k]
        return (maxOf(hits, drawn - (all - tagged))..minOf(drawn, tagged))
            .sumOf { exp(ways(tagged, it) + ways(all - tagged, drawn - it) - ways(all, drawn)) }
    }
}
