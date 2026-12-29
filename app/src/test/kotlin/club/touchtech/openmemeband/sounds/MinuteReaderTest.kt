package club.touchtech.openmemeband.sounds

import club.touchtech.openmemeband.protocol.sound.NightEar
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The night cut into minutes: each with the moment it began at, whatever the microphone, the other apps and the clock do. */
class MinuteReaderTest {
    private val clock = NightClock()
    private val told = mutableListOf<Pair<Long, FloatArray?>>()

    /** How many points came, and how many times nothing did. */
    private var heard = 0
    private var nothing = 0

    private fun reader(open: () -> Microphone?) = MinuteReader(open, clock::elapsed, clock::wall, clock::pause) { _, _, count -> if (count == 0) nothing++ else heard += count }

    private fun MinuteReader.read(minutes: Int, free: () -> FloatArray? = { FloatArray(NightEar.POINTS) }): Boolean = read(free) { at, sound ->
        told += at to sound
        if (told.size == minutes) stop()
    }

    /** One in which each half second has its own number, from 1 on. */
    private fun numbered(second: Double = 1.0, fails: (Int) -> Boolean = { false }) = PretendMicrophone(clock, second) { number, sound, place ->
        sound.fill(number + 1f, place.first, place.last + 1)
        !fails(number)
    }

    /** The sound of a minute by its half seconds: what each has at its middle. */
    private fun halves(sound: FloatArray?) = List(120) { checkNotNull(sound)[it * MinuteReader.CHUNK + MinuteReader.CHUNK / 2].toInt() }

    @Test
    fun `each minute goes on where the one before it ended`() {
        val microphone = numbered()
        assertTrue(reader { microphone }.read(3))
        assertEquals(listOf(clock.bed, clock.bed + 60, clock.bed + 120), told.map { it.first })
        assertEquals((1..360).toList(), told.flatMap { halves(it.second) })
        assertEquals(3 * NightEar.POINTS, heard)
        assertFalse("The microphone stays on", microphone.open)
    }

    @Test
    fun `a microphone that is faster or slower than the clock never gets two seconds away from it`() {
        for (second in listOf(1.001, 0.999)) {
            told.clear()
            val began = mutableListOf<Long>()
            var points = 0L
            val microphone = PretendMicrophone(clock, second) { _, _, place ->
                points += place.last + 1 - place.first
                if (place.first == 0) began += clock.wall() - 500
                true
            }
            val one = FloatArray(NightEar.POINTS)
            assertTrue(reader { microphone }.read(150) { one })
            assertEquals("Nothing is lost", 150L * NightEar.POINTS, points)
            (told zip began).forEachIndexed { minute, (kept, was) -> assertTrue("Minute $minute of $second", abs(kept.first * 1000 - was) <= 2_600) }
            assertTrue("They went apart, and were put right", told.zipWithNext { a, b -> b.first - a.first }.any { it != 60L })
        }
    }

    @Test
    fun `while another app keeps the microphone there is silence, and what comes after it is in its place`() {
        // It gives nothing from the 11th second on, and there is none for three tries, two seconds apart.
        val first = numbered { it == 20 }
        val second = numbered()
        var tries = 0
        assertTrue(reader { if (tries == 0) first.also { tries++ } else if (tries++ <= 3) null else second }.read(2))
        val (minute, next) = told
        assertEquals((1..20).toList() + List(13) { 0 } + (1..87), halves(minute.second))
        assertEquals((88..207).toList(), halves(next.second))
        assertEquals(listOf(clock.bed, clock.bed + 60), told.map { it.first })
        assertEquals(3, nothing)
        assertFalse(first.open)
    }

    @Test
    fun `a minute that nobody can take in is told as unheard, and the next one is in its place`() {
        var minutes = 0
        assertTrue(reader { numbered() }.read(3) { if (++minutes == 2) null else FloatArray(NightEar.POINTS) })
        assertEquals(listOf(clock.bed, clock.bed + 60, clock.bed + 120), told.map { it.first })
        assertNull(told[1].second)
        assertEquals((241..360).toList(), halves(told[2].second))
    }

    @Test
    fun `without a microphone for two minutes it gives up`() {
        var microphone: PretendMicrophone? = numbered { it == 60 }
        val reader = reader { microphone.also { microphone = null } }
        assertFalse(reader.read(9))
        // The minute in which it went away, and the one after it.
        assertEquals(listOf(clock.bed, clock.bed + 60), told.map { it.first })
        assertEquals((1..60).toList() + List(60) { 0 }, halves(told[0].second))
        assertTrue(checkNotNull(told[1].second).all { it == 0f })
        assertEquals(30 + MinuteReader.LOST_MS / 1000, (clock.wall() / 1000 - clock.bed), 2)
    }

    @Test
    fun `asked to stop it hands over what came of the minute, unless that is next to nothing`() {
        for ((halves, minutes) in listOf(9 to 0, 11 to 1, 125 to 1, 140 to 2)) {
            told.clear()
            lateinit var reader: MinuteReader
            val microphone = PretendMicrophone(clock) { number, _, _ -> true.also { if (number == halves - 1) reader.stop() } }
            reader = reader { microphone }
            assertTrue(reader.read(9))
            assertEquals("$halves half seconds", minutes, told.size)
        }
    }

    @Test
    fun `the time of day set by hand counts from the next minute on`() {
        val microphone = PretendMicrophone(clock) { number, _, _ -> true.also { if (number == 60) clock.set = -3_600_000 } }
        assertTrue(reader { microphone }.read(3))
        assertEquals(listOf(0L, 60 - 3_600L, 120 - 3_600L), told.map { it.first - clock.bed })
    }

    private fun assertEquals(expected: Long, actual: Long, within: Long) = assertTrue("$actual instead of $expected", abs(expected - actual) <= within)
}
