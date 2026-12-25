package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/**
 * The VO2 max of somebody who didn't exercise to have it measured, from what is known at rest: the equation that Jurca and others made from 1,863 people whom
 * the NASA measured (2005, doi:10.1016/j.amepre.2005.06.004). Of 27 equations of this kind tried on 987 adults it was the nearest to what was measured. None of
 * them could tell which way it changed from one test to the next, so this is no line to follow over the months (Peterman and others, 2020,
 * doi:10.1161/JAHA.119.015117).
 */
public object RestingVo2 {
    /** What the study asked about exercise, from the least to the most, and what each answer adds in [mets]. */
    public enum class Exercise(internal val mets: Double) {
        /** Nothing but what the day itself asks for. */
        NONE(0.0),

        /** Something light on five days a week or more, for ten minutes or longer. */
        LIGHT(0.32),

        /** What makes one breathe harder, such as walking fast, for 20 to 60 minutes a week. */
        UP_TO_AN_HOUR(1.06),

        /** The same for one to three hours a week. */
        TO_THREE_HOURS(1.76),
        OVER_THREE_HOURS(3.03),
    }

    /** In whole mL/kg/min: two people in three have theirs measured between [least] and [most]. */
    public data class Range(public val least: Int, public val most: Int)

    /** Those of the study. */
    public val AGES: IntRange = 20..70

    /** Lower or higher than these is nobody's VO2 max, as with what the band sends. */
    private val POSSIBLE = 10..100

    /** The standard error of the estimate, in METs. */
    private const val ERROR = 1.45
    private const val ML_PER_MET = 3.5

    /** [sex] 1 male, 2 female, as in UserProfile. Null outside [AGES], without one of the numbers, or where they come to what can't be. */
    public fun of(ageYears: Int, sex: Int, heightCm: Int, weightKg: Double, restingHr: Int, exercise: Exercise): Range? {
        if (ageYears !in AGES || sex !in 1..2 || heightCm <= 0 || weightKg <= 0 || restingHr <= 0) return null
        val metres = heightCm / 100.0
        val mets = 18.07 + (if (sex == 1) 2.77 else 0.0) - 0.10 * ageYears - 0.17 * weightKg / (metres * metres) - 0.03 * restingHr + exercise.mets
        fun ml(mets: Double) = (mets * ML_PER_MET).roundToInt()
        return Range(ml(mets - ERROR), ml(mets + ERROR)).takeIf { it.least in POSSIBLE && it.most in POSSIBLE }
    }
}
