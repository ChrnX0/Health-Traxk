package club.touchtech.openmemeband.protocol.discovery

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DayLinksTest {
    private val today = 20_000L
    private val days = today - 99..today

    /** A hundred days of steps by lot, and a night's pulse that is [less] lower after the days of many. */
    private fun pairs(less: Double, random: Random = Random(1)): List<DayLinks.Pair> {
        val steps = days.map { Reading(it, random.nextInt(2_000, 12_000).toDouble()) }
        val walked = steps.associate { it.day to it.value }
        val pulse = days.map { Reading(it, 60 + random.nextDouble(-1.5, 1.5) - if ((walked[it - 1] ?: 0.0) > 8_600) less else 0.0) }
        return listOf(DayLinks.Pair(DayLinks.Number("steps", steps), DayLinks.Number("pulse", pulse, noticeable = Noticeable(2.0)), after = 1))
    }

    @Test
    fun `tells what was lower after the days with much of it`() {
        val link = DayLinks.of(pairs(less = 5.0), today).single()
        assertEquals(Habits.Answer.LOWER, link.answer)
        assertTrue(link.by.value in -6.0..-4.0, "${link.by}")
    }

    @Test
    fun `calls alike what hardly differs`() {
        assertEquals(Habits.Answer.ALIKE, DayLinks.of(pairs(less = 0.0), today).single().answer)
    }

    @Test
    fun `looks at the day before, not at the same one`() {
        val same = pairs(less = 5.0).map { it.copy(after = 0) }
        // Half of each side follows a day of many steps: the two are far apart inside and hardly from each other.
        assertTrue(DayLinks.of(same, today).single().answer in listOf(Habits.Answer.ALIKE, Habits.Answer.UNKNOWN))
    }

    @Test
    fun `says nothing without enough days of both kinds`() {
        val few = pairs(less = 5.0).map { it.copy(cause = it.cause.copy(days = it.cause.days.takeLast(8))) }
        assertTrue(DayLinks.of(few, today).isEmpty())
    }
}
