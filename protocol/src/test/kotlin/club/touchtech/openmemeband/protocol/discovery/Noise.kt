package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.test.assertTrue

/** Made-up nights with nothing to find in them, for asking each discovery how often it finds something anyway. */
internal object Noise {
    /** Nights that lean on the night before by [carry] (0 = each on its own), mean 0 and spread 1. */
    fun series(random: Random, nights: Int, carry: Double = 0.0): DoubleArray {
        val gaussian = random.asJavaRandom()
        val out = DoubleArray(nights)
        for (i in out.indices) {
            val fresh = gaussian.nextGaussian()
            out[i] = if (i == 0) fresh else carry * out[i - 1] + sqrt(1 - carry * carry) * fresh
        }
        return out
    }

    /** Whole beats per minute, as the band stores them. */
    fun resting(random: Random, nights: Int, carry: Double = 0.0): List<Reading> =
        series(random, nights, carry).mapIndexed { i, z -> Reading(i.toLong(), (58 + 2.5 * z).roundToInt().toDouble()) }

    /** Lopsided, like real RMSSD. */
    fun hrv(random: Random, nights: Int, carry: Double = 0.0): List<Reading> =
        series(random, nights, carry).mapIndexed { i, z -> Reading(i.toLong(), 45 * exp(0.18 * z)) }

    fun breathing(random: Random, nights: Int, carry: Double = 0.0): List<Reading> =
        series(random, nights, carry).mapIndexed { i, z -> Reading(i.toLong(), 14.5 + 0.6 * z) }

    fun sleep(random: Random, nights: Int, carry: Double = 0.0): List<Reading> =
        series(random, nights, carry).mapIndexed { i, z -> Reading(i.toLong(), (430 + 45 * z).roundToInt().toDouble()) }

    /** Runs [finds] on [runs] different noises and checks that at least 95% of them stay silent. */
    fun assertSilent(runs: Int = 400, finds: (Random) -> Boolean) {
        val found = (0 until runs).count { finds(Random(1000 + it)) }
        assertTrue(found <= runs * 0.05, "found something in $found of $runs runs of pure noise")
    }
}
