package club.touchtech.openmemeband.sounds

import club.touchtech.openmemeband.protocol.sound.NightEar
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.expm1
import kotlin.math.ln
import kotlin.math.sign

/** The phone's clocks for a pretend night. They go on only by what is read of the microphone and what is waited for, so that hours pass in a moment. */
internal class NightClock(val bed: Long = 1_798_340_000L) {
    @Volatile private var passed = 0.0

    /** By how much somebody set the time of day. */
    @Volatile var set = 0L

    fun pass(ms: Double) {
        passed += ms
    }

    fun pause(ms: Long) = pass(ms.toDouble())

    fun elapsed(): Long = 77_000 + passed.toLong()

    fun wall(): Long = bed * 1000 + passed.toLong() + set
}

/**
 * A microphone whose every half second goes through [give], which has its number since the microphone was first asked for anything: it writes the sound,
 * all at zero before it, and says whether there was any. A second of it lasts [second] on the phone's clock.
 */
internal class PretendMicrophone(private val clock: NightClock, private val second: Double = 1.0, private val give: (Int, FloatArray, IntRange) -> Boolean) : Microphone {
    var asked = 0
        private set
    var open = true
        private set

    override fun read(into: FloatArray, at: Int, count: Int): Boolean {
        check(open) { "It was closed" }
        clock.pass(count * 1000.0 / NightEar.RATE * second)
        into.fill(0f, at, at + count)
        return give(asked++, into, at until at + count)
    }

    override fun close() {
        open = false
    }
}

/** A minute of a quiet room, over and over: a hiss 62 dB below the loudest there is. */
internal val room: FloatArray by lazy { Random(1).let { hiss -> FloatArray(NightEar.POINTS) { (hiss.nextGaussian() * 0.0008).toFloat() } } }

/** Three snores and the breaths between them, 8.8 seconds in all, as the tests of the protocol have them: "human snore.wav" by mffm, freesound.org/s/236288, CC0. */
internal val snores: FloatArray by lazy {
    val kept = File("../protocol/src/test/resources/club/touchtech/openmemeband/protocol/sound/snores.ulaw").readBytes().map {
        val far = (it.toInt() and 0xff) / 255.0 * 2 - 1
        far.sign * expm1(abs(far) * ln(256.0)) / 255
    }
    FloatArray(kept.size * 3) { kept[it / 3].let { before -> before + ((kept.getOrNull(it / 3 + 1) ?: before) - before) * (it % 3) / 3 }.toFloat() }
}
