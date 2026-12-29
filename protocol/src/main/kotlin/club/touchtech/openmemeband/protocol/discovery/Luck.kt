package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.MARGIN
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * How sure a difference is: by how far off luck alone usually brings it ([chance], in its own unit), and by how many days more than needed tell that
 * ([free]). With few of them it is Student's curve, brought to the normal one by Wallace's way.
 */
internal class Luck(val chance: Double, private val free: Double) {
    private val shrink = (8 * free + 1.0) / (8 * free + 3)

    /** How often luck alone brings a difference as large as [apart], or a larger one, to either side. */
    fun brings(apart: Double): Double = (apart / chance).let { t -> tails(shrink * sqrt(free * ln(1 + t * t / free))) }

    /** How far to each side the true difference may lie, at about 95%. It is the same way back, so that the margin leaves out "nothing" when luck does. */
    val margin: Double get() = chance * sqrt(free * (exp((MARGIN / shrink).pow(2) / free) - 1))

    /** The share of a normal curve further from its middle than [z] on either side. Abramowitz and Stegun 7.1.26. */
    private fun tails(z: Double): Double {
        val x = abs(z) / sqrt(2.0)
        val t = 1 / (1 + 0.3275911 * x)
        return t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429)))) * exp(-x * x)
    }
}
