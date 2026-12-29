package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A morning readiness score, 0–100: how recovered you look today compared with your own usual.
 * Written for this app from published ideas, not from any other app's formula:
 *
 * - **HRV against your own usual.** How many spreads last night's RMSSD is from the middle of your
 *   [PersonalRange], on the log scale; a drop below the usual range is the signal HRV-guided training
 *   acts on (Kiviniemi et al. 2007, Eur J Appl Physiol 101:743; Plews et al. 2013, Sports Med 43:773).
 *   It carries the most weight and is required: no usual, no score.
 * - **Resting heart rate up** on your usual is a long-used, if noisier, marker of fatigue,
 *   illness or overreaching (Buchheit 2014, "Monitoring training status with HR measures",
 *   Front Physiol 5:73), so it weighs less.
 * - **Sleep**: how many spreads last night's time asleep is from the middle of your usual. A night longer than
 *   one's own usual goes with a more alert morning (Vallat et al. 2022, Nat Commun 13:7116), and on real mornings
 *   this told the better one more often than hours that are the same for everybody (docs/motor-de-descobertas.md).
 * - **Recent training**: form (fitness − fatigue, Banister's model, see [FitnessFatigue]) as a share
 *   of fitness, the same acute-versus-chronic load idea as the acute:chronic workload ratio
 *   (Gabbett 2016, Br J Sports Med 50:273). Without settled form, the band's own recovery time
 *   left stands in for it.
 *
 * Each input becomes a 0–100 part; the score is their weighted average ([WEIGHT_HRV] etc.) over the
 * inputs there are, the weights re-normalised. The part that cost the most points gives the reason,
 * when it is low enough ([LOW_PART]) to be worth naming.
 */
public object Readiness {
    public const val WEIGHT_HRV: Int = 40
    public const val WEIGHT_SLEEP: Int = 25
    public const val WEIGHT_RESTING_HR: Int = 15
    public const val WEIGHT_LOAD: Int = 20

    /** Score at or above this is [Level.READY]; at or above [STEADY_FROM] is [Level.STEADY]. */
    public const val READY_FROM: Int = 70
    public const val STEADY_FROM: Int = 50

    /** From this many nights on the score errs no more than over a whole year with its changes, by 4.5 points. With 7 it errs by 5.7: docs/motor-de-descobertas.md. */
    public const val SETTLED_NIGHTS: Int = 14

    /** A part below this can be named as the reason. */
    public const val LOW_PART: Int = 60

    /** One more each time a part is worked out in another way, as the night's variability has been: what was said of a score made the old way tells nothing of the new one. */
    public const val ACCOUNT: Int = 1 + NightlyHrv.ACCOUNT

    public enum class Factor { HRV, SLEEP, RESTING_HR, LOAD }

    public enum class Level { READY, STEADY, TAKE_IT_EASY }

    /**
     * One morning's inputs. [hrvMs] is last night's RMSSD and [hrvUsual] what was usual on that morning;
     * both are needed. [sleepMinutes] is the time asleep of the whole night, naps apart. [formShare] is
     * form ÷ fitness at the end of yesterday, only once [FitnessFatigue.zone] gives a zone; [recoveryHours]
     * is the band's recovery time still left, used only without [formShare].
     */
    public data class Inputs(
        val hrvMs: Double?,
        val hrvUsual: PersonalRange?,
        val sleepMinutes: Int? = null,
        val sleepUsual: PersonalRange? = null,
        val restingHr: Int? = null,
        val restingUsual: PersonalRange? = null,
        val formShare: Double? = null,
        val recoveryHours: Double? = null,
    ) {
        /** These inputs with [factors] left out by the user; [Factor.HRV] always stays, as there is no score without it. */
        public fun without(factors: Set<Factor>): Inputs = copy(
            sleepMinutes = sleepMinutes.takeUnless { Factor.SLEEP in factors },
            restingHr = restingHr.takeUnless { Factor.RESTING_HR in factors },
            formShare = formShare.takeUnless { Factor.LOAD in factors },
            recoveryHours = recoveryHours.takeUnless { Factor.LOAD in factors },
        )
    }

    /** One input's 0–100 part and its weight. */
    public data class Part(val factor: Factor, val score: Int, val weight: Int)

    /** [reason] is the part that cost the most points, or null when none is below [LOW_PART]. */
    public data class Score(val value: Int, val level: Level, val parts: List<Part>, val reason: Factor?)

    /** What each input weighs unless the user agreed to change it. */
    public val DEFAULT_WEIGHTS: Map<Factor, Int> = mapOf(
        Factor.HRV to WEIGHT_HRV, Factor.SLEEP to WEIGHT_SLEEP, Factor.RESTING_HR to WEIGHT_RESTING_HR, Factor.LOAD to WEIGHT_LOAD,
    )

    /** Null without last night's HRV and its usual. */
    public fun score(inputs: Inputs, weights: Map<Factor, Int> = DEFAULT_WEIGHTS): Score? {
        val hrv = inputs.hrvMs?.takeIf { it > 0 } ?: return null
        val hrvUsual = inputs.hrvUsual ?: return null
        val parts = buildList {
            add(Part(Factor.HRV, hrvPart(hrv, hrvUsual), weights.getValue(Factor.HRV)))
            val slept = inputs.sleepMinutes
            val sleepUsual = inputs.sleepUsual
            if (slept != null && sleepUsual != null) add(Part(Factor.SLEEP, sleepPart(slept, sleepUsual), weights.getValue(Factor.SLEEP)))
            val resting = inputs.restingHr
            val restingUsual = inputs.restingUsual
            if (resting != null && restingUsual != null) add(Part(Factor.RESTING_HR, restingPart(resting, restingUsual), weights.getValue(Factor.RESTING_HR)))
            val load = inputs.formShare?.let(::formPart) ?: inputs.recoveryHours?.let(::recoveryPart)
            load?.let { add(Part(Factor.LOAD, it, weights.getValue(Factor.LOAD))) }
        }
        val value = average(parts).roundToInt()
        val reason = parts.filter { it.score < LOW_PART }.maxByOrNull { (100 - it.score) * it.weight }?.factor
        return Score(value, level(value), parts, reason)
    }

    /** The weighted average of [parts], over the weights there are. */
    internal fun average(parts: List<Part>): Double = parts.sumOf { it.score * it.weight }.toDouble() / parts.sumOf { it.weight }.coerceAtLeast(1)

    public fun level(score: Int): Level = when {
        score >= READY_FROM -> Level.READY
        score >= STEADY_FROM -> Level.STEADY
        else -> Level.TAKE_IT_EASY
    }

    /** 75 at your usual and 25 points for each spread: 50 one spread under it, 34 at the bottom of the usual range, 0 three spreads under. */
    public fun hrvPart(value: Double, usual: PersonalRange): Int = part(usual.deviation(value))

    /** The same as [hrvPart] with the sign turned round: a higher resting heart rate is worse. */
    public fun restingPart(restingHr: Int, usual: PersonalRange): Int = part(-usual.deviation(restingHr.toDouble()))

    /** The same as [hrvPart]: a shorter night than usual is worse. */
    public fun sleepPart(minutes: Int, usual: PersonalRange): Int = part(usual.deviation(minutes.toDouble()))

    private fun part(deviation: Double): Int = (75 + 25 * deviation).roundToInt().coerceIn(0, 100)

    /**
     * 100 down to −10 % (fresh or training as usual), falling to 70 at −30 % (the edge of
     * [FitnessFatigue.Zone.OVERREACHING]) and to 0 at −60 %.
     */
    public fun formPart(share: Double): Int = when {
        share >= -0.10 -> 100.0
        share >= -0.30 -> 100 - (-0.10 - share) / 0.20 * 30
        else -> 70 - (-0.30 - share) / 0.30 * 70
    }.roundToInt().coerceIn(0, 100)

    /** What is left at [now] of the [hours] of recovery that the band gave at [asOf] (Unix s): never more than it gave, and 0 once over. */
    public fun recoveryLeft(hours: Int, asOf: Long, now: Long): Double =
        minOf(hours.toDouble(), hours - (now - asOf) / 3600.0).coerceAtLeast(0.0)

    /** [left] in whole hours, as every page tells it: one already begun counts, and null when there is nothing left. */
    public fun recoveryShown(left: Double): Int? = ceil(left).toInt().takeIf { it > 0 }

    /** 100 with nothing left, 0 with three days or more to go. */
    public fun recoveryPart(hoursLeft: Double): Int = (100 - hoursLeft.coerceAtLeast(0.0) / 72 * 100).roundToInt().coerceIn(0, 100)
}
