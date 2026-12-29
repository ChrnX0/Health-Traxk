package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

class SetHeartsTest {
    private val start = 1_000_000L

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

    private fun set(second: Int, warmUp: Boolean = false, estimated: Boolean = false) =
        StrengthLog.Entry(8, 60.0, start + second, estimated = estimated, warmUp = warmUp)

    private fun sets(vararg seconds: Int) = seconds.map { set(it) }

    /** Of each set, by the second in which it was noted. */
    private fun hearts(rates: HeartRates, vararg exercises: List<StrengthLog.Entry>): Map<Int, Int> {
        val session = StrengthLog.Session("1", start, exercises.mapIndexed { i, sets -> StrengthLog.Exercise("Exercício $i", sets) })
        return SetHearts.of(session, rates).mapKeys { (at, _) -> (at - start).toInt() }
    }

    @Test
    fun `a set has the highest heart rate around the time it was noted`() {
        // The first was noted before the heart rate was at its highest, as on the wrist, and the second a while after.
        val rates = pulse(90, 100 to 90, 40 to 140, 5 to 140, 60 to 95, 195 to 95, 40 to 150, 5 to 150, 60 to 100)
        assertEquals(mapOf(120 to 140, 480 to 150), hearts(rates, sets(120, 480)))
    }

    @Test
    fun `what was read before the set before it was noted is of that one`() {
        val rates = pulse(100, 90 to 160, 5 to 160, 5 to 120, 35 to 120, 10 to 135, 5 to 135, 60 to 100)
        assertEquals(mapOf(102 to 160, 152 to 135), hearts(rates, sets(102, 152)))
        // Also when it is of another exercise, or a warm-up.
        assertEquals(mapOf(102 to 160, 152 to 135), hearts(rates, listOf(set(102, warmUp = true)), sets(152)))
        assertEquals(mapOf(152 to 160), hearts(rates, sets(152)))
    }

    @Test
    fun `the half minute before the next set was noted is of the next one`() {
        val rates = pulse(100, 40 to 130, 5 to 130, 15 to 110, 30 to 160, 5 to 160, 60 to 100)
        assertEquals(mapOf(45 to 130, 90 to 160), hearts(rates, sets(45, 90)))
    }

    @Test
    fun `sets noted in one go have no time of their own`() {
        val rates = pulse(90, 100 to 90, 40 to 140, 5 to 140, 60 to 95, 195 to 95, 40 to 150, 5 to 150, 200 to 100)
        assertEquals(mapOf(120 to 140), hearts(rates, sets(120, 460, 465, 472)))
        assertEquals(setOf(120, 460, 480), hearts(rates, sets(120, 460, 480)).keys)
    }

    @Test
    fun `a set written down later has none, and takes nothing from the others`() {
        val rates = pulse(90, 100 to 90, 40 to 140, 5 to 140, 60 to 95, 195 to 95, 40 to 150, 5 to 150, 60 to 100)
        val later = StrengthLog.Entry(8, 60.0, start + 121, later = true)
        assertEquals(mapOf(120 to 140, 480 to 150), hearts(rates, listOf(set(120), later, set(480))))
        assertEquals(emptyMap(), hearts(rates, listOf(later)))
    }

    @Test
    fun `with less than half of its time read a set has none`() {
        val rates = pulse(90, 100 to 90, 40 to 140, 5 to 140, 200 to 95)
        assertEquals(mapOf(120 to 140), hearts(rates.keep { it !in 60 until 100 }, sets(120)))
        assertEquals(emptyMap(), hearts(rates.keep { it !in 60 until 110 }, sets(120)))
        // The workout ended before the last set was noted.
        assertEquals(mapOf(150 to 140), hearts(rates.keep { it <= 142 }, sets(150)))
        assertEquals(emptyMap(), hearts(rates.keep { it <= 142 }, sets(170)))
        assertEquals(emptyMap(), hearts(HeartRates.of(emptyList()), sets(120)))
    }

    @Test
    fun `a reading every five seconds is close enough and one a minute is not`() {
        val rates = pulse(90, 100 to 90, 40 to 140, 15 to 140, 200 to 95)
        assertEquals(mapOf(120 to 140), hearts(rates.keep { it % 5 == 0 }, sets(120)))
        assertEquals(emptyMap(), hearts(rates.keep { it % 60 == 20 }, sets(120)))
    }

    @Test
    fun `an odd reading is not the highest`() {
        val flat = pulse(120, 300 to 120)
        val odd = HeartRates(flat.times, flat.bpm.mapIndexed { i, bpm -> if (i in 100..101) 185 else bpm }.toIntArray())
        assertEquals(mapOf(110 to 120), hearts(odd, sets(110)))
    }

    @Test
    fun `a set whose time is a guess has none, and takes nothing from the others`() {
        val rates = pulse(90, 100 to 90, 40 to 140, 5 to 140, 200 to 95)
        assertEquals(mapOf(150 to 140), hearts(rates, listOf(set(148, estimated = true), set(150))))
    }

    @Test
    fun `a session without sets has none`() = assertEquals(emptyMap(), hearts(pulse(90, 100 to 90)))
}
