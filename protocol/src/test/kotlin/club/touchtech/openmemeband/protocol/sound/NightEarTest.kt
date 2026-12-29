package club.touchtech.openmemeband.protocol.sound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.expm1
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the app's ear sees and tells, against the same network in Python, on a made-up sound and on real snores. */
class NightEarTest {
    /** A hiss that is the same each time, from -0.5 to 0.5. */
    private class Hiss {
        private var state = 1L

        fun next(): Double {
            state = (state * 1664525 + 1013904223) and 0xffffffffL
            return state / 4294967296.0 - 0.5
        }
    }

    /** Ten seconds of a hum that swells and fades, with a hiss under it. */
    private val hum by lazy {
        val hiss = Hiss()
        FloatArray(SoundPicture.STEP * SoundNetwork.COLUMNS) { n ->
            val t = n / SoundPicture.RATE.toDouble()
            val swell = (0.5 + 0.5 * sin(2 * PI * 0.25 * t)).let { it * it }
            ((1..12).sumOf { 0.05 / it * sin(2 * PI * 80 * it * t) } * swell + 0.002 * hiss.next()).toFloat()
        }
    }

    /**
     * A minute of a quiet room, in which somebody snores three times from the 20th second on: the first seconds of "human snore.wav" by mffm
     * (freesound.org/s/236288, which its author gave to everybody, CC0). They are kept with 16,000 points a second and 8 bits for each, as a telephone would.
     */
    private fun snores(): FloatArray {
        val hiss = Hiss()
        val room = sqrt(12.0) * 10.0.pow(-62.0 / 20)
        val sound = FloatArray(NightEar.POINTS) { (hiss.next() * room).toFloat() }
        val kept = checkNotNull(javaClass.getResourceAsStream("snores.ulaw")).use { it.readBytes() }.map {
            val far = (it.toInt() and 0xff) / 255.0 * 2 - 1
            far.sign * expm1(abs(far) * ln(256.0)) / 255
        }
        for (i in 0 until kept.size * 3) {
            val before = kept[i / 3]
            sound[20 * NightEar.RATE + i] = (before + ((kept.getOrNull(i / 3 + 1) ?: before) - before) * (i % 3) / 3).toFloat()
        }
        return sound
    }

    /** As the Python version tells them, which has the first of them begin a third of a second earlier. */
    private val told = listOf(HeardSound(SoundKind.SNORE, 63, 3, 19), HeardSound(SoundKind.SNORE, 72, 4, 20), HeardSound(SoundKind.SNORE, 82, 5, 21))

    // --- against Python ---

    @Test
    fun `the picture of a sound is the one that the network learnt from`() {
        val picture = SoundPicture.of(hum, 0, SoundNetwork.COLUMNS)
        val columns = listOf(0, 100, 500, 1023)
        // As the Python version has them.
        val expected = mapOf(
            3 to listOf(-0.3942, 0.2666, 0.2674, -0.6200), 20 to listOf(-0.6639, 0.1490, 0.1499, -0.8254),
            60 to listOf(-0.8245, -1.2452, -1.1493, -1.2909), 127 to listOf(-0.4193, -0.1833, -0.1596, -0.2711),
        )
        for ((band, shades) in expected) for ((column, shade) in columns zip shades) {
            assertEquals(shade, picture[band * SoundNetwork.COLUMNS + column].toDouble(), 0.002, "band $band, column $column")
        }
    }

    @Test
    fun `the network sees and tells what it does in Python`() {
        val maps = SoundNetwork.of(SoundPicture.of(hum, 0, SoundNetwork.COLUMNS))
        val seen = mapOf(Triple(0, 0, 0) to -0.3636, Triple(7, 1, 5) to -0.3350, Triple(100, 2, 16) to -0.3196, Triple(200, 3, 25) to -0.2013, Triple(383, 3, 31) to -0.3296)
        for ((place, value) in seen) {
            val (line, row, cell) = place
            assertEquals(value, maps[(line * SoundNetwork.HEIGHT + row) * SoundNetwork.CELLS + cell].toDouble(), 0.01, "$place")
        }
        val kinds = SoundNetwork.kinds(maps, SoundNetwork.CELLS)
        for ((cell, noise) in mapOf(0 to 0.282, 3 to 0.999, 9 to 0.0, 12 to 0.976, 20 to 0.060, 24 to 0.848, 31 to 0.976)) {
            assertEquals(noise, kinds[SoundNetwork.NOISE * SoundNetwork.CELLS + cell].toDouble(), 0.02, "noise in cell $cell")
            assertEquals(0.0, kinds[SoundNetwork.SNORE * SoundNetwork.CELLS + cell].toDouble(), 0.01, "a snore in cell $cell")
        }
        val means = FloatArray(SoundNetwork.LINES) { line ->
            (0 until SoundNetwork.HEIGHT * SoundNetwork.CELLS).map { maps[line * SoundNetwork.HEIGHT * SoundNetwork.CELLS + it] }.average().toFloat()
        }
        val names = SoundNetwork.names(means)
        val sources = names.dropLast(NoiseSource.SPEECH + 1)
        assertEquals(0.2902, sources[sources.lastIndex - NoiseSource.LAUGH.labels].toDouble(), 0.01, "music")
        assertEquals(0.0, sources.takeLast(NoiseSource.LAUGH.labels).max().toDouble(), 0.01, "no laugh in snoring")
        assertEquals(0.0038, names.last().toDouble(), 0.001, "snoring")
        assertTrue(sources.dropLast(NoiseSource.LAUGH.labels + 1).all { it < 0.01 }, "nothing else")
    }

    // --- a minute ---

    @Test
    fun `real snores are told, by whichever phone`() {
        val sound = snores()
        assertEquals(HeardMinute(1_000, -62, HeardMinute.QUARTERS, told), NightEar.hear(1_000, sound))
        // One whose microphone tells everything 40 dB fainter.
        assertEquals(HeardMinute(1_000, -102, HeardMinute.QUARTERS, told), NightEar.hear(1_000, FloatArray(sound.size) { sound[it] / 100 }))
    }

    @Test
    fun `while another app has the microphone nothing is heard, and nothing is lost of the rest`() {
        val sound = snores()
        // Android gives pure silence in place of the sound.
        sound.fill(0f, 0, 10 * NightEar.RATE)
        sound.fill(0f, 40 * NightEar.RATE)
        val minute = NightEar.hear(0, sound)
        assertEquals(30 * 4, minute.heard)
        assertEquals(told.map { it.cell }, minute.sounds.map { it.cell })
        // Nobody knows how quiet a room is that was heard for less than ten seconds.
        sound.fill(0f, 0, 31 * NightEar.RATE)
        assertEquals(HeardMinute(0, null, 9 * 4, emptyList()), NightEar.hear(0, sound))
        assertNull(NightEar.hear(0, FloatArray(NightEar.POINTS)).quiet)
    }

    @Test
    fun `a quiet room has no sounds`() {
        val hiss = Hiss()
        assertEquals(emptyList(), NightEar.hear(0, FloatArray(NightEar.POINTS) { (hiss.next() * 0.002).toFloat() }).sounds)
    }
}
