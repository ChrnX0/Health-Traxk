package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class DaysSoFarTest {
    @Test
    fun `today is not missing before it has what the others have`() {
        assertEquals(3, DaysSoFar.of(listOf(true, true, true, false), open = 3))
        assertEquals(4, DaysSoFar.of(listOf(true, true, true, true), open = 3))
    }

    @Test
    fun `a day that is over counts with or without it`() {
        assertEquals(4, DaysSoFar.of(listOf(true, false, true, false), open = null))
        assertEquals(3, DaysSoFar.of(listOf(true, false, true, false), open = 3))
    }

    @Test
    fun `says which days those are`() {
        assertEquals(listOf(0, 1), DaysSoFar.which(listOf(true, false, false), open = 2))
        assertEquals(listOf(0, 1, 2), DaysSoFar.which(listOf(true, false, true), open = 2))
        assertEquals(listOf(0), DaysSoFar.which(listOf(false), open = 0))
    }

    @Test
    fun `with nothing but today, today is what there is`() {
        assertEquals(1, DaysSoFar.of(listOf(false), open = 0))
        assertEquals(1, DaysSoFar.of(listOf(true), open = 0))
        assertEquals(0, DaysSoFar.of(emptyList(), open = null))
    }

    @Test
    fun `a goal is held against the days with a value`() {
        val week = listOf(9_000, null, 3_000, 1_000, null)
        assertEquals(DaysSoFar.Tally(1, 2), DaysSoFar.reached(week, 8_000, open = 3), "today can still reach it")
        assertEquals(DaysSoFar.Tally(1, 3), DaysSoFar.reached(week, 8_000, open = null), "a week that is over")
        assertEquals(DaysSoFar.Tally(3, 3), DaysSoFar.reached(week, 1_000, open = 3))
        assertEquals(DaysSoFar.Tally(0, 1), DaysSoFar.reached(listOf(null, 1_000), 8_000, open = 1))
        assertEquals(DaysSoFar.Tally(0, 0), DaysSoFar.reached(listOf(null, null), 8_000, open = 1))
    }
}
