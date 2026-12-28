package club.touchtech.openmemeband.protocol.activity

import kotlin.math.sqrt

/** Whole numbers only, so that made-up beats come out the same as those of the Python version of an account, which is what was tried on recorded nights. */
internal class Dice(private var x: Long) {
    fun share(): Double {
        x = (x * 1_103_515_245 + 12_345) and 0x7FFF_FFFF
        return x / 2_147_483_648.0
    }

    fun normal(): Double = ((1..6).sumOf { share() } - 3) / sqrt(0.5)
}
