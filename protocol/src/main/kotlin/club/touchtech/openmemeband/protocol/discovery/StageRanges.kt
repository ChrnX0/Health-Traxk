package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepStageAverages
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import kotlin.math.roundToInt

/**
 * How much of each stage is usual in a night as long as this one. The deep sleep comes in the first hours and most of the REM towards the
 * morning. So a short night has less REM than the others whatever the body does, and a larger part of it is deep. What a person's nights
 * have in minutes is told by a line along how long they slept.
 *
 * The time awake can't go by such a line. It is what makes many a night long, so the line would take nights long for that reason as a sign
 * that long nights have more of it, and find any time awake odd in a short one. It goes by the part of the night it usually takes.
 *
 * How both were chosen, on made-up nights: docs/motor-de-descobertas.md.
 */
public object StageRanges {
    /**
     * The minutes usual on the morning of [day], from the [nights] by the day they ended on, and only for the stages that [night] tells of.
     * The same nights say it as for every other number: see [PersonalRange.ordinaryDays]. Nothing with less than a week of them.
     */
    public fun before(nights: Map<Long, SleepStageMinutes>, day: Long, night: SleepStageMinutes, unusual: Set<Long>): Map<SleepStage, IntRange> =
        usual(nights, day, night, 1, unusual)

    /**
     * [before] for the [average] of some nights, the earliest of which ended on the day [first]: in nights as long as these were on average. An average
     * moves less than one night, the less the more nights it has. The few nights with much time awake count in the average, so they do in its middle too.
     */
    public fun ofAverage(nights: Map<Long, SleepStageMinutes>, first: Long, average: SleepStageAverages, unusual: Set<Long>): Map<SleepStage, IntRange> =
        usual(nights, first, average.each, average.nights, unusual)

    /** [night] is the average of as many as [averaged]. */
    private fun usual(nights: Map<Long, SleepStageMinutes>, day: Long, night: SleepStageMinutes, averaged: Int, unusual: Set<Long>): Map<SleepStage, IntRange> {
        val lately = nights.filterKeys { it in day - PersonalRange.WINDOW_DAYS until day }
        fun usual(stage: SleepStage): IntRange? {
            val length = night.lengthAnd(stage)?.first ?: return null
            val known = buildMap { lately.forEach { (day, n) -> n.lengthAnd(stage)?.let { put(day, it) } } }
            val ordinary = PersonalRange.ordinaryDays(known.keys, unusual).map(known::getValue)
            val range = if (stage == SleepStage.AWAKE) {
                PersonalRange.rangeOfAverage(ordinary.map { (whole, minutes) -> minutes / whole.toDouble() }, averaged, step = 1.0 / length)
                    ?.let { it.start * length..it.endInclusive * length }
            } else {
                PersonalRange.rangeAlong(ordinary.map { (whole, minutes) -> whole.toDouble() to minutes.toDouble() }, length.toDouble(), averaged, step = 1.0)
            } ?: return null
            return (range.start.roundToInt().coerceIn(0, length)..range.endInclusive.roundToInt().coerceIn(0, length)).takeIf { it.first < it.last }
        }
        return buildMap { SleepStage.entries.forEach { stage -> usual(stage)?.let { put(stage, it) } } }
    }

    /** How long the night was, and the minutes of [stage] in it. It is as long as one slept, and for the time awake that is counted too. */
    private fun SleepStageMinutes.lengthAnd(stage: SleepStage): Pair<Int, Int>? {
        val minutes = of(stage) ?: return null
        return asleep?.let { (if (stage == SleepStage.AWAKE) it + minutes else it) to minutes }
    }
}

/** Where [minutes] falls. */
public fun IntRange.position(minutes: Int): PersonalRange.Position = when {
    minutes < first -> PersonalRange.Position.BELOW
    minutes > last -> PersonalRange.Position.ABOVE
    else -> PersonalRange.Position.WITHIN
}

/** The stages of one night beside what is [usual] of each in a night as long, see [StageRanges]. */
public data class NightStages(val minutes: SleepStageMinutes, val usual: Map<SleepStage, IntRange>) {
    /** Where this night's [stage] falls. Null when the night doesn't tell of it, or too few before it do. */
    public fun position(stage: SleepStage): PersonalRange.Position? = minutes.of(stage)?.let { usual[stage]?.position(it) }

    /**
     * Those that stood out (see [PersonalRange.STANDS_OUT]), the furthest first. The light sleep is what the others leave of the night, and a night
     * with little REM always has more of it: it is told only when it is the only one.
     */
    public val stoodOut: List<SleepStage>
        get() {
            fun beyond(stage: SleepStage): Double {
                val lasted = minutes.of(stage) ?: return 0.0
                val range = usual[stage] ?: return 0.0
                return maxOf(range.first - lasted, lasted - range.last) / (range.last - range.first).toDouble()
            }
            val far = usual.keys.filter { beyond(it) >= PersonalRange.STANDS_OUT }.sortedByDescending(::beyond)
            return far.filter { it != SleepStage.LIGHT }.ifEmpty { far }
        }
}

/** The average of each stage over some nights beside what is [usual] for such an average, see [StageRanges.ofAverage]. */
public data class AverageStages(val minutes: SleepStageAverages, val usual: Map<SleepStage, IntRange>)
