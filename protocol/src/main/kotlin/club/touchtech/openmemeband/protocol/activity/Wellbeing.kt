package club.touchtech.openmemeband.protocol.activity

/**
 * What the user notes about how they feel, kept apart from what the band measured.
 * Days are epoch days, times epoch seconds.
 */
public object Wellbeing {
    /** Idea 103. [intensity] is 1 (slight) to 5 (strong); [minutes] is null when it wasn't written down. */
    public data class Symptom(
        val id: String,
        val name: String,
        val start: Long,
        val intensity: Int,
        val minutes: Int?,
        val note: String = "",
    ) : java.io.Serializable

    /** Idea 105. Tension before and after, 1 (calm) to 5 (tense); heart rates only when the band sent them. */
    public data class Breathing(
        val start: Long,
        val seconds: Int,
        val pattern: String,
        val before: Int?,
        val after: Int?,
        val bpmBefore: Int?,
        val bpmAfter: Int?,
    )

    /** How the user said they felt at [at], 1 (awful) to 5 (great), noted on the band. */
    public data class Mood(val id: String, val at: Long, val level: Int)

    public enum class Outcome { HELPED, NO_CHANGE, NOT_PRACTICAL }

    /** Idea 044: advice the user chose to try, and what came of it. */
    public data class Tip(val id: String, val text: String, val since: Long, val review: Long, val outcome: Outcome? = null, val note: String = "")

    /** Idea 104: days on which goals don't count, both ends included. */
    public data class Pause(val id: String, val from: Long, val to: Long, val reason: String = "")

    /** The tips to ask about on [today], the longest waiting first. */
    public fun due(tips: List<Tip>, today: Long): List<Tip> = tips.filter { it.outcome == null && it.review <= today }.sortedBy { it.review }

    public fun isPaused(pauses: List<Pause>, day: Long): Boolean = pauses.any { day in it.from..it.to }

    /** A measurement on days with a symptom next to days without. It describes; it says nothing about cause. */
    public data class Comparison(val withDays: Int, val withoutDays: Int, val withMedian: Double, val withoutMedian: Double)

    /** Null until there are [MIN_WITH] days with the symptom and [MIN_WITHOUT] without that have a value. */
    public fun compare(values: Map<Long, Double>, marked: Set<Long>): Comparison? {
        val with = values.filterKeys { it in marked }.values
        val without = values.filterKeys { it !in marked }.values
        if (with.size < MIN_WITH || without.size < MIN_WITHOUT) return null
        return Comparison(with.size, without.size, median(with), median(without))
    }

    private fun median(v: Collection<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    public const val MIN_WITH: Int = 3
    public const val MIN_WITHOUT: Int = 7
}

/** A breathing rhythm: seconds in, hold, out, hold. */
public enum class BreathPattern(public val inS: Int, public val holdS: Int, public val outS: Int, public val restS: Int) {
    LONG_OUT(4, 0, 6, 0),
    EVEN(5, 0, 5, 0),
    BOX(4, 4, 4, 4),
    ;

    public enum class Phase { IN, HOLD, OUT, REST }

    /** Where a session is: the [phase], whole seconds [left] in it, and how full the lungs are, 0 to 1. */
    public data class Step(val phase: Phase, val left: Int, val fill: Float)

    public val cycleS: Int get() = inS + holdS + outS + restS

    /** [seconds] rounded up to whole breaths, so a session never ends mid-breath. */
    public fun sessionSeconds(seconds: Int): Int = (seconds + cycleS - 1) / cycleS * cycleS

    /**
     * What the wrist feels as [phase] starts, in milliseconds of motor on, off, on…: breathing in is short
     * taps that come closer together, breathing out is one long vibration, holding is stillness (null).
     */
    public fun wrist(phase: Phase): List<Int>? = when (phase) {
        Phase.IN -> buildList {
            val length = inS * 1000
            var at = 0
            while (at + TAP_MS <= length) {
                add(TAP_MS)
                val gap = FIRST_GAP_MS - (FIRST_GAP_MS - LAST_GAP_MS) * at / length
                at += TAP_MS + gap
                if (at + TAP_MS <= length) add(gap)
            }
        }
        Phase.OUT -> listOf(OUT_MS)
        Phase.HOLD, Phase.REST -> null
    }

    public fun at(elapsedMs: Long): Step {
        var t = Math.floorMod(elapsedMs, cycleS * 1000L)
        for ((phase, s) in listOf(Phase.IN to inS, Phase.HOLD to holdS, Phase.OUT to outS, Phase.REST to restS)) {
            val length = s * 1000L
            if (t < length) {
                val done = t.toFloat() / length
                val fill = when (phase) {
                    Phase.IN -> done
                    Phase.HOLD -> 1f
                    Phase.OUT -> 1f - done
                    Phase.REST -> 0f
                }
                return Step(phase, ((length - t + 999) / 1000).toInt(), fill)
            }
            t -= length
        }
        error("unreachable")
    }

    private companion object {
        const val TAP_MS = 100
        const val FIRST_GAP_MS = 900
        const val LAST_GAP_MS = 200
        const val OUT_MS = 1_200
    }
}
