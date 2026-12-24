package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.PulseFalls.Rest
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PulseFallsTest {
    private val start = 1_000L

    /** A heart rate in straight lines, one reading a second: each of [steps] is how many seconds it takes and where it ends. */
    private fun pulse(from: Int, vararg steps: Pair<Int, Int>): HeartRates {
        val bpm = mutableListOf(from.toDouble())
        steps.forEach { (seconds, to) ->
            val begin = bpm.last()
            for (s in 1..seconds) bpm += begin + (to - begin) * s / seconds
        }
        return HeartRates.of(bpm.mapIndexed { i, v -> start + i to v.roundToInt() })
    }

    private fun HeartRates.keep(which: (Int) -> Boolean) = HeartRates.of(times.zip(bpm.asIterable()).filter { (time, _) -> which((time - start).toInt()) })

    private fun falls(rates: HeartRates, to: Long = rates.times.last()) = PulseFalls.of(rates, start, to)

    private fun drops(rates: HeartRates) = assertNotNull(falls(rates)).rests.map { it.drop }

    @Test
    fun `each time the effort lets up counts once`() {
        val found = assertNotNull(falls(pulse(100, 60 to 150, 20 to 150, 100 to 110, 60 to 150, 20 to 150, 120 to 90, 60 to 140)))
        assertEquals(listOf(24, 30), found.rests.map { it.drop })
        assertEquals(listOf(150, 150), found.rests.map { it.fromBpm })
    }

    @Test
    fun `a rest is told by the minute that fell the most`() {
        // The heart rate takes half a minute to begin to settle.
        val slowToBegin = pulse(120, 20 to 150, 10 to 150, 30 to 147, 60 to 107, 60 to 104)
        assertEquals(listOf(Rest(start + 60, 147, 107)), falls(slowToBegin)?.rests)
    }

    @Test
    fun `a heart rate that only wobbles or drifts down has no rest`() {
        assertEquals(emptyList(), drops(pulse(140, 30 to 147, 30 to 139, 30 to 146, 30 to 138, 30 to 147, 30 to 140)))
        assertEquals(emptyList(), drops(pulse(130, 30 to 160, 600 to 130)))
    }

    @Test
    fun `a pause shorter than a minute is not told`() {
        assertEquals(emptyList(), drops(pulse(100, 60 to 150, 45 to 125, 60 to 155, 45 to 128, 60 to 150)))
    }

    @Test
    fun `the last rest needs no effort after it`() {
        assertEquals(listOf(30), drops(pulse(100, 60 to 150, 20 to 150, 80 to 110)))
    }

    @Test
    fun `a fall that began where nothing was read is left out`() {
        val set = pulse(100, 60 to 150, 20 to 150, 140 to 80, 60 to 140)
        assertEquals(listOf(30), drops(set))
        // The hole takes the first seconds of the fall: how high it began is not known.
        assertEquals(emptyList(), drops(set.keep { it !in 70 until 100 }))
        // In the middle of the effort it takes nothing from the fall.
        assertEquals(listOf(30), drops(set.keep { it !in 20 until 50 }))
    }

    @Test
    fun `a reading every five seconds is close enough and one a minute is not`() {
        val set = pulse(100, 60 to 150, 20 to 150, 120 to 90, 60 to 140)
        assertEquals(listOf(30), drops(set.keep { it % 5 == 0 }))
        assertNull(falls(set.keep { it % 60 == 0 }))
        assertNull(falls(HeartRates.of(emptyList()), start + 600))
    }

    @Test
    fun `an odd reading is not a peak`() {
        val flat = pulse(120, 200 to 120)
        val odd = HeartRates(flat.times, flat.bpm.mapIndexed { i, bpm -> if (i in 80..81) 165 else bpm }.toIntArray())
        assertEquals(emptyList(), drops(odd))
    }

    @Test
    fun `only the workout is looked at`() {
        val rates = pulse(100, 60 to 150, 20 to 150, 120 to 90)
        assertEquals(emptyList(), assertNotNull(falls(rates, to = start + 90)).rests)
    }

    @Test
    fun `it says how much of the workout was read closely`() {
        val whole = assertNotNull(falls(pulse(120, 600 to 120)))
        assertEquals(100, whole.quality.coveragePercent)
        val half = assertNotNull(falls(pulse(120, 600 to 120), to = start + 1_200))
        assertEquals(50, half.quality.coveragePercent)
    }

    @Test
    fun `what is usual takes four rests`() {
        fun of(vararg drops: Int) = PulseFalls(drops.mapIndexed { i, drop -> Rest(start + 200L * i, 140 + i, 140 + i - drop) }, MetricQuality.of(100, drops.size))
        assertNull(of(20, 25, 30).usual)
        assertEquals(PulseDrop(26, 142, inRests = true), of(20, 27, 40, 25).usual)
        assertEquals(27, of(20, 27, 40, 25, 31).usual?.bpm)
        assertEquals(40, of(20, 27, 40, 25).biggest?.drop)
        assertNull(of().biggest)
    }
}
