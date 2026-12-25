package club.touchtech.openmemeband.protocol.activity

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Where a load stands among the people who compete in powerlifting: those of the same sex and age and of about the same body weight, with no equipment but
 * belt and sleeves, at meets that test for drugs. The numbers come from the open results of the OpenPowerlifting project, by way of
 * tools/strength/marks.py, which tells who counts, how they were worked out and how far they are from people who were left out of them.
 *
 * All of these people train for it: to lift less than half of them is no weakness, and a mark is no load to try.
 */
public object CompetedLifts {
    public enum class Lift { SQUAT, BENCH_PRESS, DEADLIFT }

    /** How many in 100 lift less, between [least] and [most]. 0 is fewer than 5, and 100 more than 95: the numbers tell no more than that of the ends. */
    public data class Place(public val least: Int, public val most: Int)

    /** Those of the results that were used. */
    public val AGES: IntRange = 18..74

    /** Of so many in 100 the numbers tell, and of nobody nearer to either end. */
    public val SHARES: IntRange = STEP..100 - STEP

    /** People of one sex, of [ages], at one body weight, in one lift. */
    public class People internal constructor(public val ages: IntRange, private val middle: Double, private val spread: Double, private val steps: DoubleArray) {
        /** The load, in kilograms, that [share] in 100 of them don't reach, one of [SHARES]. */
        public fun mark(share: Int): Double {
            val i = (share / STEP - 1).coerceIn(0, steps.size - 2)
            return exp(middle + spread * (steps[i] + (steps[i + 1] - steps[i]) * (share.toDouble() / STEP - 1 - i)))
        }

        /**
         * Where the most that somebody can lift once stands, when [kg] was worked out from a set of so many [reps], from 1 to 10: as far to each side as the
         * [error], and never under the heaviest load that they have [lifted].
         */
        public fun place(kg: Double, reps: Int, lifted: Double): Place {
            val off = kg * error(reps)
            return Place(under(maxOf(kg - off, lifted)), under(maxOf(kg + off, lifted)))
        }

        /** How many in 100 lift less than [kg]. */
        private fun under(kg: Double): Int {
            val at = (ln(kg) - middle) / spread
            val i = steps.indexOfLast { it <= at }.coerceIn(0, steps.size - 2)
            val share = (STEP * (i + 1 + (at - steps[i]) / (steps[i + 1] - steps[i]))).roundToInt()
            return if (share < SHARES.first) 0 else if (share > SHARES.last) 100 else share
        }
    }

    /** The people to stand among, or null when there are too few of them. [sex] is 1 for men and 2 for women, as in UserProfile. */
    public fun people(lift: Lift, sex: Int, ageYears: Int, weightKg: Double): People? {
        val weights = weights(sex, ageYears) ?: return null
        if (weightKg < weights.first || weightKg > weights.last) return null
        val people = if (sex == 1) MEN else WOMEN
        val table = people.lifts[lift.ordinal]
        val band = band(ageYears)
        val at = ln(weightKg / people.middleKg)
        val ages = if (band == 0) AGES.first..19 else 5 * band + 15..5 * band + 19
        return People(ages, table.middle(band, at), table.spread(band, at), table.steps)
    }

    /** The body weights, in whole kilograms, that enough people of this sex and age have: 100 within a tenth of it, in each lift. */
    public fun weights(sex: Int, ageYears: Int): IntRange? =
        if (ageYears !in AGES) null else when (sex) { 1 -> MEN; 2 -> WOMEN; else -> null }?.weights?.get(band(ageYears))

    /**
     * How far the most that somebody can lift once may be from what a set of so many [reps] tells of it, as a part of it: two people in three are nearer than
     * this. At 80% of that load people differ by 2.51 repetitions (one standard deviation), and at 60% by 4.36 (Nuzzo and others, 2024,
     * doi:10.1007/s40279-023-01937-7); between and beyond the two, and what it makes of the load by the equation of [StrengthRecords], are ours.
     */
    public fun error(reps: Int): Double {
        if (reps <= 1) return 0.0
        val left = 37.0 - reps
        val part = 100 * left / 36
        return 2.51 * (4.36 / 2.51).pow((80 - part) / 20) / left
    }

    /** The lift that an exercise called [name] is, when the name leaves no doubt. */
    public fun named(name: String): Lift? {
        val words = ExerciseMuscles.words(name) - FILLERS
        return names(words)?.takeIf { it.sure.any(words::contains) && words.all { word -> word in it.words } }?.lift
    }

    /** Whether an exercise called [name] may be one of the lifts: only the person can tell which way "Supino" is done. */
    public fun mayBe(name: String): Boolean = names(ExerciseMuscles.words(name)) != null

    /** The ways of calling a lift by [root]: with nothing but [sure] and [also], and one of [sure] at least. Any of [others] makes it another exercise. */
    private class Name(val lift: Lift, val root: String, val sure: Set<String>, val also: Set<String> = emptySet(), val others: Set<String> = OTHERS) {
        val words = sure + also + root
    }

    private fun names(words: List<String>): Name? = NAMES.firstOrNull { it.root in words && words.none(it.others::contains) }

    private val FILLERS = setOf("com", "de", "na", "no", "with")

    /** What tells another way of doing one of the lifts, which lets more or less be lifted. */
    private val OTHERS = setOf(
        "air", "articulado", "bodyweight", "box", "bulgaro", "bulgarian", "cable", "cabo", "caixa", "close", "corpo", "declinado", "decline", "deficit", "dip",
        "dumbbell", "elastico", "fechada", "fechado", "front", "frontal", "goblet", "hack", "halter", "haltere", "hex", "hexagonal", "inclinado", "incline", "jump",
        "kettlebell", "leg", "machine", "maquina", "overhead", "parede", "perna", "pistol", "polia", "rack", "romanian", "romeno", "salto", "single", "smith",
        "split", "stiff", "trap", "unilateral", "wall",
    )

    private val NAMES = listOf(
        Name(Lift.SQUAT, "agachamento", setOf("livre", "barra"), others = OTHERS + "sumo"),
        Name(Lift.SQUAT, "squat", setOf("squat"), setOf("back", "barbell", "high", "low", "bar"), OTHERS + "sumo"),
        Name(Lift.BENCH_PRESS, "supino", setOf("reto", "horizontal", "barra")),
        Name(Lift.BENCH_PRESS, "bench", setOf("press", "barbell"), setOf("flat")),
        Name(Lift.DEADLIFT, "terra", setOf("terra"), setOf("levantamento", "barra", "convencional", "sumo")),
        Name(Lift.DEADLIFT, "deadlift", setOf("deadlift"), setOf("barbell", "conventional", "sumo")),
    )

    /** Each mark of a [Table] is for one twentieth more of the people. */
    private const val STEP = 5

    /** Where an age is in the bands of the sport: 18 and 19 years, and then by fives. */
    private fun band(ageYears: Int): Int = if (ageYears < 20) 0 else ageYears / 5 - 3

    /** The [weights] are by band, and the logarithms of a body weight are counted from [middleKg]. */
    private class Sex(val middleKg: Double, val weights: List<IntRange>, val lifts: List<Table>)

    /**
     * What tools/strength/marks.py prints. The logarithm of a load is its middle, plus its spread times one of the [steps]. The middle has a number for each
     * band and three for the logarithm of the body weight, its square and its cube; the two [youngest] bands have two more of their own. The logarithm of the
     * spread has a number for each band and two for the weight.
     */
    private class Table(
        val bands: DoubleArray,
        val weight: DoubleArray,
        val youngest: DoubleArray,
        val spreads: DoubleArray,
        val spreadWeight: DoubleArray,
        val steps: DoubleArray,
    ) {
        fun middle(band: Int, at: Double): Double {
            val own = if (band < 2) youngest[2 * band] * at + youngest[2 * band + 1] * at * at else 0.0
            return bands[band] + weight[0] * at + weight[1] * at * at + weight[2] * at * at * at + own
        }

        fun spread(band: Int, at: Double): Double = exp(spreads[band] + spreadWeight[0] * at + spreadWeight[1] * at * at)
    }

    private val MEN = Sex(
        80.0,
        listOf(48..167, 48..185, 52..185, 53..184, 54..178, 57..165, 59..155, 59..150, 60..141, 60..132, 61..117, 66..108),
        listOf(
            // Squat, 107,279 people.
            Table(
                doubleArrayOf(5.2482, 5.2846, 5.2908, 5.2697, 5.2255, 5.1920, 5.1558, 5.1061, 5.0570, 4.9826, 4.8901, 4.7558),
                doubleArrayOf(0.6358, -0.2792, 0.0527),
                doubleArrayOf(0.0222, -0.1916, 0.0211, -0.0345),
                doubleArrayOf(-1.9830, -2.0063, -1.9524, -1.8963, -1.8389, -1.8268, -1.7587, -1.7938, -1.6645, -1.5707, -1.5239, -1.4420),
                doubleArrayOf(-0.2180, 0.9964),
                doubleArrayOf(-2.3872, -1.7459, -1.3629, -1.0836, -0.8534, -0.6538, -0.4762, -0.3080, -0.1503, 0.0000, 0.1455, 0.2916, 0.4406, 0.5945, 0.7564, 0.9387, 1.1425, 1.3884, 1.7388),
            ),
            // Bench press, 120,017 people.
            Table(
                doubleArrayOf(4.7831, 4.8391, 4.8577, 4.8579, 4.8387, 4.8242, 4.8064, 4.7688, 4.7413, 4.6840, 4.6144, 4.5155),
                doubleArrayOf(0.6801, -0.2846, 0.0218),
                doubleArrayOf(-0.0159, -0.2423, -0.0215, -0.0944),
                doubleArrayOf(-1.9564, -1.9625, -1.9364, -1.8868, -1.8219, -1.8370, -1.8292, -1.8246, -1.8170, -1.7433, -1.6940, -1.6223),
                doubleArrayOf(-0.1844, 0.8763),
                doubleArrayOf(-2.3409, -1.7408, -1.3720, -1.0946, -0.8647, -0.6642, -0.4808, -0.3080, -0.1536, -0.0001, 0.1493, 0.2978, 0.4473, 0.6047, 0.7703, 0.9545, 1.1662, 1.4304, 1.8134),
            ),
            // Deadlift, 111,734 people.
            Table(
                doubleArrayOf(5.3884, 5.4281, 5.4355, 5.4186, 5.3831, 5.3510, 5.3164, 5.2787, 5.2390, 5.1832, 5.1286, 5.0168),
                doubleArrayOf(0.4952, -0.3075, -0.0573),
                doubleArrayOf(-0.0064, -0.2439, 0.0098, -0.0972),
                doubleArrayOf(-2.1017, -2.1191, -2.0674, -2.0229, -1.9668, -1.9490, -1.9232, -1.9286, -1.8741, -1.7758, -1.7801, -1.6697),
                doubleArrayOf(-0.2313, 0.7994),
                doubleArrayOf(-2.3467, -1.7118, -1.3455, -1.0658, -0.8368, -0.6451, -0.4640, -0.3030, -0.1481, 0.0004, 0.1449, 0.2943, 0.4397, 0.5976, 0.7562, 0.9426, 1.1458, 1.4085, 1.7787),
            ),
        ),
    )

    private val WOMEN = Sex(
        65.0,
        listOf(40..127, 40..142, 42..146, 43..153, 43..146, 44..142, 46..131, 47..119, 47..108, 47..99, 51..83, 58..74),
        listOf(
            // Squat, 54,963 people.
            Table(
                doubleArrayOf(4.7555, 4.8053, 4.8076, 4.7732, 4.7328, 4.6982, 4.6432, 4.5907, 4.5162, 4.4227, 4.3504, 4.2539),
                doubleArrayOf(0.4394, -0.4828, 0.4643),
                doubleArrayOf(0.1501, -0.1309, 0.1080, -0.0408),
                doubleArrayOf(-1.7571, -1.7974, -1.7829, -1.7391, -1.7163, -1.6602, -1.6143, -1.6019, -1.5400, -1.4408, -1.3685, -1.3364),
                doubleArrayOf(0.0313, 0.6059),
                doubleArrayOf(-2.3946, -1.7636, -1.3859, -1.0957, -0.8642, -0.6652, -0.4844, -0.3146, -0.1549, -0.0003, 0.1481, 0.2965, 0.4503, 0.6064, 0.7668, 0.9447, 1.1560, 1.4088, 1.7539),
            ),
            // Bench press, 59,420 people.
            Table(
                doubleArrayOf(4.1452, 4.1931, 4.1813, 4.1643, 4.1376, 4.1182, 4.0906, 4.0449, 3.9882, 3.9347, 3.8553, 3.7585),
                doubleArrayOf(0.3837, -0.4999, 0.6449),
                doubleArrayOf(0.1304, -0.4035, 0.0658, -0.1950),
                doubleArrayOf(-1.6490, -1.6550, -1.6469, -1.6415, -1.6589, -1.6361, -1.6208, -1.6090, -1.6113, -1.5898, -1.5625, -1.5868),
                doubleArrayOf(-0.0752, 0.2974),
                doubleArrayOf(-2.1553, -1.6615, -1.3310, -1.0660, -0.8490, -0.6556, -0.4784, -0.3096, -0.1555, -0.0001, 0.1572, 0.3141, 0.4741, 0.6459, 0.8278, 1.0249, 1.2592, 1.5484, 1.9661),
            ),
            // Deadlift, 57,823 people.
            Table(
                doubleArrayOf(4.9113, 4.9645, 4.9708, 4.9477, 4.9210, 4.9002, 4.8601, 4.8215, 4.7779, 4.7304, 4.6769, 4.5970),
                doubleArrayOf(0.3256, -0.3996, 0.2778),
                doubleArrayOf(0.0942, -0.1734, 0.0549, -0.0803),
                doubleArrayOf(-1.9058, -1.9396, -1.9229, -1.8850, -1.8814, -1.8404, -1.8266, -1.8029, -1.7803, -1.7491, -1.6887, -1.6004),
                doubleArrayOf(-0.1061, 0.3900),
                doubleArrayOf(-2.3134, -1.7393, -1.3815, -1.1000, -0.8643, -0.6647, -0.4835, -0.3144, -0.1511, -0.0010, 0.1499, 0.2997, 0.4541, 0.6134, 0.7834, 0.9685, 1.1802, 1.4413, 1.8089),
            ),
        ),
    )
}
