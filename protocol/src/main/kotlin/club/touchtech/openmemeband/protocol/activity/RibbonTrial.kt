package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/**
 * A fair reading test between two pictures of the same day, the ribbon and the plain list: each day is
 * shown for a few seconds in one of them, then asked about. The answers come from the data, not from an opinion.
 */
public object RibbonTrial {
    public enum class Format { RIBBON, LIST }

    /** MOST_STEPS and HIGHEST_PULSE ask for a part of the day, LONG_GAP for yes or no. */
    public enum class Topic { MOST_STEPS, HIGHEST_PULSE, LONG_GAP }

    /** [answer] is a [Part] ordinal, or 1 for yes and 0 for no. */
    public data class Question(val topic: Topic, val answer: Int)

    public enum class Part { DAWN, MORNING, AFTERNOON, EVENING }

    public data class Round(val day: DayRibbon.Day, val format: Format, val questions: List<Question>)

    public data class Score(val right: Int, val asked: Int) {
        val share: Double get() = if (asked == 0) 0.0 else right.toDouble() / asked
    }

    public enum class Verdict { RIBBON, LIST, TIE, TOO_FEW }

    /** The questions [day] has a clear answer to. A close call between two parts of the day is not asked. */
    public fun questions(day: DayRibbon.Day, zone: ZoneId): List<Question> {
        val parts = day.slots.groupBy { s ->
            val local = Instant.ofEpochSecond(s.start).atZone(zone)
            // The evening before belongs to the night, not to this day's evening.
            if (local.toLocalDate() != day.date) null else Part.entries[local.hour / 6]
        }
        fun clearest(minimum: Double, value: (DayRibbon.Slot) -> Double): Int? {
            val ranked = Part.entries.map { it to parts[it].orEmpty().sumOf(value) }.sortedByDescending { it.second }
            val (best, second) = ranked[0] to ranked[1]
            return best.first.ordinal.takeIf { best.second >= minimum && best.second >= second.second * CLEAR_MARGIN }
        }
        return listOfNotNull(
            clearest(MIN_STEPS) { it.steps.toDouble() }?.let { Question(Topic.MOST_STEPS, it) },
            clearest(MIN_PULSE) { ((it.pulse ?: 0.0) - 0.3).coerceAtLeast(0.0) }?.let { Question(Topic.HIGHEST_PULSE, it) },
            Question(Topic.LONG_GAP, if (day.moments.any { it.kind == DayRibbon.MomentKind.NO_READING }) 1 else 0),
        )
    }

    /**
     * Each day once, in random order. Formats are dealt in pairs of days with as many questions as
     * possible in common, so neither gets the easy ones.
     */
    public fun rounds(days: List<DayRibbon.Day>, zone: ZoneId, random: Random): List<Round> {
        val ready = days.filter { it.coverage >= MIN_COVERAGE }.map { it to questions(it, zone) }
            .shuffled(random).sortedBy { (_, q) -> q.sumOf { 1 shl it.topic.ordinal } * 2 + (q.last().answer) }
        val pairs = ready.chunked(2).flatMap { pair ->
            val formats = Format.entries.shuffled(random)
            pair.mapIndexed { i, (day, q) -> Round(day, formats[i], q) }
        }
        return pairs.shuffled(random)
    }

    public fun verdict(ribbon: Score, list: Score): Verdict = when {
        ribbon.asked < MIN_ASKED || list.asked < MIN_ASKED -> Verdict.TOO_FEW
        ribbon.share >= list.share + TIE_MARGIN -> Verdict.RIBBON
        list.share >= ribbon.share + TIE_MARGIN -> Verdict.LIST
        else -> Verdict.TIE
    }

    /** Below this there is nothing to look at in either picture. */
    private const val MIN_COVERAGE = 0.15
    private const val CLEAR_MARGIN = 1.4
    private const val MIN_STEPS = 800.0
    private const val MIN_PULSE = 0.8
    private const val MIN_ASKED = 8

    /** With about 20 questions a side, one or two answers are luck. */
    private const val TIE_MARGIN = 0.1
}
