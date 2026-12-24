package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns.Day
import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MonthlyPatternsTest {
    private fun days(n: Int, day: (Int) -> Day) = List(n, day)

    @Test
    fun `clock times are compared across midnight`() {
        val before = days(30) { Day(false, bedtime = if (it % 2 == 0) 23 * 60 + 40 else 23 * 60 + 50) }
        val now = days(30) { Day(false, bedtime = if (it % 2 == 0) 10 else 30) }
        val change = MonthlyPatterns.of(now, before).changes.single()
        assertEquals(MonthlyPatterns.Change(Kind.BEDTIME, 23 * 60 + 45, 20, 35), change)
    }

    @Test
    fun `small differences and thin periods stay out`() {
        val steady = MonthlyPatterns.of(days(30) { Day(false, steps = 8_300) }, days(30) { Day(false, steps = 8_000) })
        assertEquals(setOf(Kind.STEPS), steady.compared)
        assertTrue(steady.changes.isEmpty())

        val thin = MonthlyPatterns.of(days(30) { Day(false, steps = if (it < 9) 12_000 else null) }, days(30) { Day(false, steps = 4_000) })
        assertTrue(thin.compared.isEmpty() && thin.changes.isEmpty())
        assertEquals(9, thin.coverage.first { it.kind == Kind.STEPS }.days)
        assertTrue(MonthlyPatterns.of(emptyList(), emptyList()).changes.isEmpty())
    }

    @Test
    fun `weekends are set against weekdays`() {
        val r = MonthlyPatterns.of(days(28) { Day(weekend = it % 7 >= 5, sleepMinutes = if (it % 7 >= 5) 480 else 400) }, emptyList())
        assertEquals(listOf(MonthlyPatterns.Change(Kind.SLEEP, 400, 480, 80)), r.weekend)
        assertTrue(r.compared.isEmpty())
    }

    @Test
    fun `weeks average only the days they have`() {
        assertEquals(listOf(10, null, 4), MonthlyPatterns.weekly(listOf(null, 8, 12, null, null, null, null) + List(7) { null } + listOf(4)))
    }

    @Test
    fun `a week's average waits for today to end, unless today is all there is`() {
        val week = listOf(8_000, 15_000, 8_000, 8_000, 8_000, 8_000, 8_000)
        val steps = week + 8_000 + 1_000
        assertEquals(listOf(9_000, 4_500), MonthlyPatterns.weekly(steps))
        assertEquals(listOf(9_000, 8_000), MonthlyPatterns.weekly(steps, open = 8))
        assertEquals(listOf(9_000, 4_500), MonthlyPatterns.weekly(steps, open = -1), "today isn't one of these days")
        assertEquals(listOf(9_000, 1_000), MonthlyPatterns.weekly(week + 1_000, open = 7))
    }

    @Test
    fun `a change names the days behind it`() {
        val before = (0L until 6L).map { MonthlyPatterns.Day(weekend = false, steps = 5_000, date = it) }
        val now = (6L until 12L).map { MonthlyPatterns.Day(weekend = false, steps = if (it == 7L) null else 9_000, date = it) }
        val change = MonthlyPatterns.of(now, before).changes.single()
        assertEquals((0L until 6L).toList(), change.beforeDays.map { it.date })
        assertEquals(listOf(6L, 8L, 9L, 10L, 11L), change.nowDays.map { it.date })
    }
}
