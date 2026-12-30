package club.touchtech.openmemeband.protocol.hometest

/**
 * Lying, and then standing: what the pulse and the blood pressure do.
 *
 * Five minutes lying, a measure of the pressure, up, and measures after one and three minutes standing. A fall of 20 mmHg in the upper number or of 10 in the
 * lower one within three minutes is what doctors call orthostatic hypotension, and a pulse that rises by 30 or more without such a fall is one of the signs
 * they look for in postural tachycardia, which takes more than this test to tell (Freeman and others, 2011, https://doi.org/10.1007/s10286-011-0119-5).
 */
public object StandTest {
    public const val REST_MS: Long = 5 * 60_000L
    public const val ONE_MS: Long = 60_000L
    public const val THREE_MS: Long = 3 * 60_000L

    /** A cuff takes about so long, so each measure has this long before the next thing. */
    public const val MEASURE_MS: Long = 60_000L

    public const val FAST_RISE: Int = 30

    public enum class Phase { REST, LYING, STANDING, ONE, WAIT, THREE, OVER }

    /** [lying] is how long ago it began, and [standing] how long ago one got up, null before that. In milliseconds. */
    public fun phase(lying: Long, standing: Long?): Phase = when {
        standing == null -> if (lying < REST_MS) Phase.REST else Phase.LYING
        standing < ONE_MS -> Phase.STANDING
        standing < ONE_MS + MEASURE_MS -> Phase.ONE
        standing < THREE_MS -> Phase.WAIT
        standing < THREE_MS + MEASURE_MS -> Phase.THREE
        else -> Phase.OVER
    }

    public data class Pressure(public val systolic: Int, public val diastolic: Int)

    public fun dropped(lying: Pressure, standing: Pressure): Boolean = lying.systolic - standing.systolic >= 20 || lying.diastolic - standing.diastolic >= 10

    /** In beats a minute, null where too few were heard. */
    public data class Pulses(public val lying: Int?, public val one: Int?, public val three: Int?) {
        /** How far it went up standing. */
        public val rise: Int? get() = lying?.let { from -> listOfNotNull(one, three).maxOrNull()?.minus(from) }
    }

    /** Each reading is a moment and a pulse: [lying] by the time since one lay down, [standing] by the time since one got up. */
    public fun pulses(lying: List<Pair<Long, Int>>, standing: List<Pair<Long, Int>>): Pulses = Pulses(
        lying = middle(lying, REST_MS - 60_000, REST_MS),
        one = middle(standing, ONE_MS - 15_000, ONE_MS + 15_000),
        three = middle(standing, THREE_MS - 30_000, THREE_MS),
    )

    private fun middle(readings: List<Pair<Long, Int>>, from: Long, to: Long): Int? {
        val within = readings.filter { it.first in from..to }.map { it.second }.sorted()
        return within.takeIf { it.size >= LEAST }?.let { it[it.size / 2] }
    }

    private const val LEAST = 5
}

/** One test of [StandTest]. [at] is the Unix second at which one got up, which also tells which pressures of the cuff belong to it. */
public data class StandTry(
    public val at: Long,
    public val pulses: StandTest.Pulses,
    public val dizzy: Boolean = false,
    /** As typed, where the cuff didn't send them: lying, after one minute and after three. */
    public val lying: StandTest.Pressure? = null,
    public val one: StandTest.Pressure? = null,
    public val three: StandTest.Pressure? = null,
)
