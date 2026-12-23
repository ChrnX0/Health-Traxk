package club.touchtech.openmemeband.ui.trends

import club.touchtech.openmemeband.protocol.activity.TrendWindow
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/** What the Trends page says about the days it holds. */
class TrendsMathTest {
    private val today = LocalDate.of(2026, 12, 23) // Wednesday

    private fun day(date: LocalDate, steps: Int?, sleep: Int? = null) =
        TrendDay(date, steps, null, null, null, null, null, sleep, null, null)

    private fun page(steps: Map<LocalDate, Int>, workouts: Map<LocalDate, Int> = emptyMap()): TrendPage {
        val days = TrendWindow.weeks(today, 0, DayOfWeek.MONDAY).days
        return TrendPage(
            Trends(TrendRange.WEEK, days.last(), days.map { day(it, steps[it]) }, today),
            days.map { workouts[it] ?: 0 }, days.map { null }, days.map { null }, null,
        )
    }

    private val full = mapOf(today.minusDays(2) to 9_000, today.minusDays(1) to 11_000, today to 1_000)

    @Test
    fun `today, still under way, stays out of the daily average`() {
        assertEquals(10_000, page(full).trends.dailyAverage { it.steps })
        assertEquals(1_000, page(mapOf(today to 1_000)).trends.dailyAverage { it.steps })
    }

    @Test
    fun `one day is too little for a verdict`() {
        val goals = listOf(DailyGoal(GoalKind.STEPS, 8_000))
        assertEquals(GoalVerdict.UNKNOWN, goalDays(goals, page(mapOf(today.minusDays(1) to 2_000))).single().verdict())
        assertEquals(GoalVerdict.MIXED, goalDays(goals, page(full)).single().verdict())
    }

    @Test
    fun `a day nothing was recorded on is not a day without a workout`() {
        val goals = listOf(DailyGoal(GoalKind.WORKOUT, 1))
        val row = goalDays(goals, page(mapOf(today to 3_000, today.minusDays(1) to 4_000), mapOf(today.minusDays(1) to 1))).single()
        assertEquals(1, row.count)
        assertEquals(2, row.days)
        assertEquals(1, goalDays(goals, page(emptyMap(), mapOf(today to 1))).single().days)
    }

    @Test
    fun `the band's recovery time runs down as the hours pass`() {
        val asOf = 1_000_000L
        assertEquals(12, RecoverySnapshot.now(18, asOf, asOf + 6 * 3_600)?.hours)
        assertNull("over, so there is nothing left to recover", RecoverySnapshot.now(18, asOf, asOf + 40 * 3_600))
        assertEquals("no time of arrival: as the band gave it", 18, RecoverySnapshot.now(18, null, asOf)?.hours)
    }
}
