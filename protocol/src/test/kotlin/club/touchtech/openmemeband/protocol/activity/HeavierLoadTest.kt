package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.HeavierLoad.Last
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeavierLoadTest {
    /** The exercise after sessions on these days, each as "12x60 11x60"; "w10x20" is a warm-up and "8" a set with only the body's weight. */
    private fun exercise(vararg sessions: Pair<Int, String>): StrengthRecords.Exercise = StrengthRecords.of(
        sessions.map { (day, sets) ->
            val each = sets.split(" ").mapIndexed { k, s ->
                val (reps, kg) = s.removePrefix("w").split("x").let { it[0].toInt() to it.getOrNull(1)?.toDouble() }
                Entry(reps, kg, day * DAY + 60L * (k + 1), warmUp = s.startsWith("w"))
            }
            Session("${day * DAY}", day * DAY, listOf(Exercise("Supino", each)))
        },
    ).single()

    /** What the last of the [sessions] says on the day after it. */
    private fun last(goal: Int, vararg sessions: Pair<Int, String>): Last? = HeavierLoad.last(exercise(*sessions), goal, now = (sessions.last().first + 1) * DAY)

    @Test
    fun `with every set past the goal the load can go up by 2 to 10 percent`() {
        val last = assertNotNull(last(10, 1 to "12x60 11x60 11x60"))
        assertTrue(last.canGoUp)
        assertEquals(60.0, last.kg)
        assertEquals(listOf(12, 11, 11), last.reps)
        assertEquals(DAY, last.session)
        assertEquals(61.2, last.least)
        assertEquals(66.0, last.most)
    }

    @Test
    fun `a set that only reached the goal didn't go past it`() {
        val last = assertNotNull(last(10, 1 to "12x60 11x60 10x60"))
        assertFalse(last.canGoUp)
        assertEquals(2, last.past)
        val low = assertNotNull(last(10, 1 to "8x60 6x60"))
        assertFalse(low.canGoUp)
        assertEquals(0, low.past)
    }

    @Test
    fun `only the heaviest load of the last time tells, whatever came before and beside it`() {
        // Up to the load of the day and down again: the others don't say how the heaviest went.
        val ramp = assertNotNull(last(10, 1 to "w15x20 12x50 11x60 8x40"))
        assertEquals(listOf(11), ramp.reps)
        assertTrue(ramp.canGoUp)
        // It went up already, and the goal isn't there yet with the new one.
        val up = assertNotNull(last(10, 1 to "12x60 12x60", 4 to "9x62.5 8x62.5"))
        assertEquals(62.5, up.kg)
        assertFalse(up.canGoUp)
    }

    @Test
    fun `after a lighter day it doesn't go up from there`() {
        val easy = assertNotNull(last(10, 1 to "8x65", 4 to "10x60 9x60", 8 to "15x40 15x40"))
        assertFalse(easy.canGoUp)
        assertEquals(60.0, easy.heavier, "the goal was reached with that one, and not with 65")
        // One that was too heavy says nothing against going up from what is done now.
        assertTrue(assertNotNull(last(10, 1 to "6x65 5x65", 4 to "12x60 11x60")).canGoUp)
        // Eight weeks later it is where the person is now.
        assertTrue(assertNotNull(last(10, 4 to "12x60", 4 + 57 to "12x40")).canGoUp)
        assertFalse(assertNotNull(last(10, 4 to "12x60", 4 + 56 to "12x40")).canGoUp)
    }

    @Test
    fun `during a session the last time is the one before it`() {
        val e = exercise(1 to "11x60", 4 to "8x62.5")
        assertEquals(DAY, assertNotNull(HeavierLoad.last(e, 10, now = 4 * DAY)).session)
        assertNull(HeavierLoad.last(e, 10, now = DAY))
    }

    @Test
    fun `after more than eight weeks without it the last time says nothing of now`() {
        val e = exercise(1 to "12x60 11x60")
        assertTrue(assertNotNull(HeavierLoad.last(e, 10, now = (1 + 56) * DAY)).canGoUp)
        assertNull(HeavierLoad.last(e, 10, now = (1 + 56) * DAY + 1))
    }

    @Test
    fun `with only the body's weight there is no load to go up from`() {
        assertNull(last(10, 1 to "12 11 11"))
        assertEquals(10.0, assertNotNull(last(5, 1 to "8 6x10")).kg, "the set with a load")
        assertNull(last(5, 1 to "6x10", 4 to "12 11"), "the last time had none")
        assertNull(last(5, 1 to "6x10", 4 to "8x0"), "nor from nothing")
    }

    @Test
    fun `the loads told are inside the 2 to 10 percent, to a tenth of a kilogram`() {
        fun told(kg: String) = last(10, 1 to "12x$kg")?.let { it.least to it.most }
        assertEquals(7.2 to 7.7, told("7"))
        assertEquals(23.0 to 24.7, told("22.5"))
        assertEquals(104.3 to 112.4, told("102.25"))
        assertEquals(1.1 to 1.1, told("1"))
        assertNull(told("0.5"), "there is no tenth between 2% and 10% more")
    }

    private companion object {
        const val DAY = 86_400L
    }
}
