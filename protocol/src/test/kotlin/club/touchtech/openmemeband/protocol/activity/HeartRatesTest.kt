package club.touchtech.openmemeband.protocol.activity

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class HeartRatesTest {
    private fun HeartRates.pairs() = times.zip(bpm.asIterable())

    @Test
    fun `readings in any order come out oldest first, and minutes without one are left out`() {
        val rates = HeartRates.of(listOf(120L to 70, 0L to 60, 60L to 0, 180L to 65))
        assertEquals(listOf(0L to 60, 120L to 70, 180L to 65), rates.pairs())
        assertEquals(0, HeartRates.of(emptyList()).size)
    }

    @Test
    fun `the place of a moment is its first reading, or the next one`() {
        val rates = HeartRates.of(listOf(10L to 60, 20L to 61, 20L to 62, 30L to 63))
        assertEquals(listOf(0, 0, 1, 1, 3, 3, 4), listOf(0L, 10L, 11L, 20L, 21L, 30L, 31L).map(rates::placeOf))
        assertEquals(0, HeartRates.of(emptyList()).placeOf(5))
    }

    /** Drawn, and held against the plain way: both in one list, put in order without changing who comes first. */
    @Test
    fun `two joined are one in order, the first one's before the other's of the same moment`() {
        val random = Random(4)
        repeat(300) {
            fun drawn() = HeartRates.of(List(random.nextInt(12)) { random.nextLong(10) to random.nextInt(1, 200) })
            val (one, other) = drawn() to drawn()
            assertEquals((one.pairs() + other.pairs()).sortedBy { it.first }, (one + other).pairs())
        }
    }
}
