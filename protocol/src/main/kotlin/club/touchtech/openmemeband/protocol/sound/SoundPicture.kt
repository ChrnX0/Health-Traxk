package club.touchtech.openmemeband.protocol.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/**
 * What a sound looks like to [SoundNetwork]: how loud it is in each hundredth of a second, in 128 bands that grow wider from the lowest to 15 kHz, as
 * they do for the ear. EfficientAT's networks learnt from this picture (see NOTICE). Theirs is made of 32,000 points a second and this one of the 48,000
 * that a phone's microphone gives, but both tell the sound apart in steps of 31.25 Hz over the same 25 ms, so the picture is the same one.
 */
internal object SoundPicture {
    const val RATE: Int = 48_000
    const val BANDS: Int = 128

    /** Points of the sound from one column of the picture to the next, a hundredth of a second, and how many each column hears, around its own. */
    const val STEP: Int = 480
    const val HEARD: Int = 1200

    /** The waves are told apart in steps of [RATE] / [SIZE], and a third of [SIZE] is a power of two. */
    private const val SIZE = 1536
    private const val THIRD = SIZE / 3
    private const val HZ = RATE.toDouble() / SIZE
    private const val HIGHEST_HZ = 15_000.0

    /** The network's own picture has this many points a second. Each is less a share of the one before it, which makes the high sounds stand out. */
    private const val ITS_RATE = 32_000
    private const val SHARE = 0.97

    /** Its columns hear 800 points, so a wave is so many times stronger here, and its power that many times over. */
    private const val STRONGER = RATE.toDouble() / ITS_RATE

    /** The picture is the logarithm of the power, brought near to nought. */
    private const val LEAST = 1e-5
    private const val MIDDLE = 4.5
    private const val SPREAD = 5.0

    /** How much each point of a column counts: less and less towards its two ends, or they would sound like a click. */
    private val fade = FloatArray(HEARD) { (0.5 - 0.5 * cos(2 * PI * it / (HEARD - 1))).toFloat() }

    private val cosine = FloatArray(SIZE) { cos(2 * PI * it / SIZE).toFloat() }
    private val sine = FloatArray(SIZE) { sin(2 * PI * it / SIZE).toFloat() }

    /** Where each point goes before the waves are told apart: its number, with its nine bits the other way round. */
    private val turned = IntArray(THIRD) { Integer.reverse(it) ushr (32 - THIRD.countTrailingZeroBits()) }

    /** The steps of 31.25 Hz that one band hears, from [first] on, and how much each counts. */
    private class Band(val first: Int, val shares: FloatArray)

    private val bands: List<Band> = run {
        // The mel scale as Kaldi has it. A band grows from the middle of the one before it to its own, and falls to that of the next.
        fun mel(hz: Double) = 1127 * ln(1 + hz / 700)
        val apart = mel(HIGHEST_HZ) / (BANDS + 1)
        List(BANDS) { band ->
            fun share(step: Int): Double {
                val at = mel(step * HZ) / apart - band
                return minOf(at, 2 - at)
            }
            val heard = (0 until SIZE / 2).filter { share(it) > 0 }
            Band(heard.first(), FloatArray(heard.size) { (share(heard.first() + it) * louder(heard.first() + it)).toFloat() })
        }
    }

    private fun louder(step: Int): Double = (1 + SHARE * SHARE - 2 * SHARE * cos(2 * PI * step * HZ / ITS_RATE)) / (STRONGER * STRONGER)

    /**
     * The picture of [columns] hundredths of a second of [sound], whose points go from -1 to 1, with the first column around the point [from]: all the
     * columns of the lowest band, then those of the next. The sound is made [gain] times as strong. Around [sound] there is silence.
     */
    fun of(sound: FloatArray, from: Int, columns: Int, gain: Float = 1f): FloatArray {
        val picture = FloatArray(BANDS * columns)
        val real = FloatArray(SIZE)
        val other = FloatArray(SIZE)
        val power = FloatArray(SIZE / 2)
        val next = FloatArray(SIZE / 2)
        // Two columns at a time: the one is told as the real part of the points and the other as their imaginary part, and they come apart at the end.
        for (column in 0 until columns step 2) {
            lay(sound, from + column * STEP - HEARD / 2, gain, real)
            if (column + 1 < columns) lay(sound, from + (column + 1) * STEP - HEARD / 2, gain, other) else other.fill(0f)
            for (third in 0..2) apart(real, other, third * THIRD)
            join(real, other, power, next)
            draw(power, picture, column, columns)
            if (column + 1 < columns) draw(next, picture, column + 1, columns)
        }
        return picture
    }

    /** Puts the points of [sound] from [first] on in [points]: each third one, from the first, from the second and from the third, each turned. */
    private fun lay(sound: FloatArray, first: Int, gain: Float, points: FloatArray) {
        points.fill(0f)
        for (i in maxOf(0, -first) until minOf(HEARD, sound.size - first)) points[i % 3 * THIRD + turned[i / 3]] = sound[first + i] * fade[i] * gain
    }

    /** Tells apart the waves in the [THIRD] points from [at] on (Cooley and Tukey's way, two halves at a time). */
    private fun apart(real: FloatArray, other: FloatArray, at: Int) {
        var half = 1
        while (half < THIRD) {
            val turn = SIZE / (2 * half)
            for (start in at until at + THIRD step 2 * half) {
                for (i in 0 until half) {
                    val c = cosine[i * turn]
                    val s = sine[i * turn]
                    val low = start + i
                    val high = low + half
                    val r = real[high] * c + other[high] * s
                    val o = other[high] * c - real[high] * s
                    real[high] = real[low] - r
                    other[high] = other[low] - o
                    real[low] += r
                    other[low] += o
                }
            }
            half *= 2
        }
    }

    /** Joins the three thirds into the waves of all points, and gives the power of each in the [first] column and in the [second]. */
    private fun join(real: FloatArray, other: FloatArray, first: FloatArray, second: FloatArray) {
        for (step in 1 until SIZE / 2) {
            // A wave and the one that turns the other way: together they tell the two columns apart.
            var r = 0f
            var o = 0f
            var backR = 0f
            var backO = 0f
            val back = SIZE - step
            for (third in 0..2) {
                val place = third * THIRD + step % THIRD
                val angle = third * step % SIZE
                r += real[place] * cosine[angle] + other[place] * sine[angle]
                o += other[place] * cosine[angle] - real[place] * sine[angle]
                val backPlace = third * THIRD + back % THIRD
                val backAngle = third * back % SIZE
                backR += real[backPlace] * cosine[backAngle] + other[backPlace] * sine[backAngle]
                backO += other[backPlace] * cosine[backAngle] - real[backPlace] * sine[backAngle]
            }
            first[step] = ((r + backR) * (r + backR) + (o - backO) * (o - backO)) / 4
            second[step] = ((o + backO) * (o + backO) + (r - backR) * (r - backR)) / 4
        }
    }

    private fun draw(power: FloatArray, picture: FloatArray, column: Int, columns: Int) {
        for ((place, band) in bands.withIndex()) {
            var sum = 0f
            for (i in band.shares.indices) sum += power[band.first + i] * band.shares[i]
            picture[place * columns + column] = ((ln(sum + LEAST) + MIDDLE) / SPREAD).toFloat()
        }
    }
}
