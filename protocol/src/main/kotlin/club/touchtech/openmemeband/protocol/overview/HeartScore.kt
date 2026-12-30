package club.touchtech.openmemeband.protocol.overview

import kotlin.math.roundToInt

/**
 * The American Heart Association's score of heart health, Life's Essential 8: eight parts of 0 to 100 points each, and their plain average. The points are
 * those of Table 1 of Lloyd-Jones et al., Circulation 2022;146:e18 (https://pmc.ncbi.nlm.nih.gov/articles/PMC10503546), for adults of 20 years on.
 * The diet is counted with the 16 questions of the MEPA screener, one point each, as that paper's supplement gives them for one person.
 */
public object HeartScore {
    public const val ADULT: Int = 20

    public enum class Part { DIET, ACTIVITY, NICOTINE, SLEEP, BMI, CHOLESTEROL, GLUCOSE, PRESSURE }

    public enum class Nicotine { NEVER, QUIT_5_YEARS, QUIT_1_YEAR, QUIT_LATELY, VAPES, SMOKES }

    /** What is known of the person. Null is what nobody told or measured; the medicines and diabetes count only beside their numbers. */
    public data class Inputs(
        /** How many of the 16 things of the diet are true of them. */
        val diet: Int? = null,
        /** Minutes of a week, the vigorous ones counted twice. */
        val activity: Int? = null,
        val nicotine: Nicotine? = null,
        val smokerAtHome: Boolean = false,
        /** The average night, in hours. */
        val sleep: Double? = null,
        val bmi: Double? = null,
        /** Total cholesterol less HDL, mg/dL. */
        val nonHdl: Double? = null,
        val cholesterolMedicine: Boolean = false,
        /** Fasting, mg/dL. */
        val glucose: Double? = null,
        val hba1c: Double? = null,
        val diabetes: Boolean = false,
        val systolic: Double? = null,
        val diastolic: Double? = null,
        val pressureMedicine: Boolean = false,
    )

    /** The points of each part that can be told. */
    public fun parts(of: Inputs): Map<Part, Int> = listOfNotNull(
        of.diet?.let { Part.DIET to diet(it) },
        of.activity?.let { Part.ACTIVITY to activity(it) },
        of.nicotine?.let { Part.NICOTINE to nicotine(it, of.smokerAtHome) },
        of.sleep?.let { Part.SLEEP to sleep(it) },
        of.bmi?.let { Part.BMI to bmi(it) },
        of.nonHdl?.let { Part.CHOLESTEROL to lessMedicine(cholesterol(it), of.cholesterolMedicine) },
        glucose(of)?.let { Part.GLUCOSE to it },
        if (of.systolic == null || of.diastolic == null) null else Part.PRESSURE to lessMedicine(pressure(of.systolic, of.diastolic), of.pressureMedicine),
    ).toMap()

    /** The score, only with all eight: an average of some of them is another number. */
    public fun total(parts: Map<Part, Int>): Int? = if (parts.size < Part.entries.size) null else parts.values.average().roundToInt()

    private fun lessMedicine(points: Int, medicine: Boolean) = if (medicine) (points - 20).coerceAtLeast(0) else points

    private fun diet(met: Int) = when {
        met >= 15 -> 100
        met >= 12 -> 80
        met >= 8 -> 50
        met >= 4 -> 25
        else -> 0
    }

    private fun activity(minutes: Int) = when {
        minutes >= 150 -> 100
        minutes >= 120 -> 90
        minutes >= 90 -> 80
        minutes >= 60 -> 60
        minutes >= 30 -> 40
        minutes >= 1 -> 20
        else -> 0
    }

    private fun nicotine(use: Nicotine, atHome: Boolean): Int {
        val points = when (use) {
            Nicotine.NEVER -> 100
            Nicotine.QUIT_5_YEARS -> 75
            Nicotine.QUIT_1_YEAR -> 50
            Nicotine.QUIT_LATELY, Nicotine.VAPES -> 25
            Nicotine.SMOKES -> 0
        }
        return lessMedicine(points, atHome)
    }

    private fun sleep(hours: Double) = when {
        hours < 4 -> 0
        hours < 5 -> 20
        hours < 6 -> 40
        hours < 7 -> 70
        hours < 9 -> 100
        hours < 10 -> 90
        else -> 40
    }

    private fun bmi(bmi: Double) = when {
        bmi < 25 -> 100
        bmi < 30 -> 70
        bmi < 35 -> 30
        bmi < 40 -> 15
        else -> 0
    }

    private fun cholesterol(nonHdl: Double) = when {
        nonHdl < 130 -> 100
        nonHdl < 160 -> 60
        nonHdl < 190 -> 40
        nonHdl < 220 -> 20
        else -> 0
    }

    /**
     * Whether a test is in the range of diabetes while the person says they have none. The table has no points for that: it is for a doctor to say which it
     * is.
     */
    public fun untold(of: Inputs): Boolean = !of.diabetes && ((of.glucose ?: 0.0) >= 126 || (of.hba1c ?: 0.0) >= 6.5)

    private fun glucose(of: Inputs): Int? {
        if (of.diabetes) return of.hba1c?.let {
            when {
                it < 7 -> 40
                it < 8 -> 30
                it < 9 -> 20
                it < 10 -> 10
                else -> 0
            }
        }
        if (untold(of) || (of.glucose == null && of.hba1c == null)) return null
        // With both, the one further from normal.
        return if ((of.glucose ?: 0.0) >= 100 || (of.hba1c ?: 0.0) >= 5.7) 60 else 100
    }

    private fun pressure(systolic: Double, diastolic: Double) = when {
        systolic >= 160 || diastolic >= 100 -> 0
        systolic >= 140 || diastolic >= 90 -> 25
        systolic >= 130 || diastolic >= 80 -> 50
        systolic >= 120 -> 75
        else -> 100
    }
}
