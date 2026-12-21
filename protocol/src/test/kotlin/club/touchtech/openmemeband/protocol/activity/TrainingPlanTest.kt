package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.TrainingPlan.Recorded
import club.touchtech.openmemeband.protocol.activity.TrainingPlan.Session
import club.touchtech.openmemeband.protocol.activity.TrainingPlan.Status
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrainingPlanTest {
    private val monday = LocalDate.of(2026, 12, 21).toEpochDay()

    private fun plan(id: String, day: Long, sport: Int = 1, at: Int? = null, minutes: Int? = 30, status: Status = Status.OPEN, workout: Long? = null) =
        Session(id, day, at, sport, minutes, null, "", status, workout)

    private fun done(day: Long, at: Int = 600, sport: Int = 1, minutes: Int = 40) =
        Recorded(day * 86_400 + at * 60, day, at, sport, minutes * 60, null)

    @Test
    fun `a week starts on Monday`() {
        for (d in 0L..20L) {
            val date = LocalDate.ofEpochDay(TrainingPlan.mondayOf(monday + d))
            assertEquals(DayOfWeek.MONDAY, date.dayOfWeek)
        }
        assertEquals(monday, TrainingPlan.mondayOf(monday + 6))
        assertEquals(DayOfWeek.MONDAY, LocalDate.ofEpochDay(TrainingPlan.mondayOf(-5)).dayOfWeek)
    }

    @Test
    fun `sessions take the nearest workout of the same sport and day, once`() {
        val morning = done(monday, 420)
        val evening = done(monday, 1100)
        val matched = TrainingPlan.match(listOf(plan("pm", monday, at = 1080), plan("am", monday, at = 430), plan("extra", monday, at = 1200)), listOf(morning, evening))
        assertEquals(mapOf("am" to morning, "pm" to evening), matched)
        assertEquals(emptyMap(), TrainingPlan.match(listOf(plan("bike", monday, sport = 6)), listOf(morning)))
    }

    @Test
    fun `the user's choice wins and a skipped session gets nothing`() {
        val w = done(monday + 1, sport = 6)
        val sessions = listOf(plan("open", monday + 1, sport = 6), plan("picked", monday, status = Status.DONE, workout = w.start), plan("no", monday + 1, 6, status = Status.SKIPPED))
        assertEquals(mapOf("picked" to w), TrainingPlan.match(sessions, listOf(w)))
    }

    @Test
    fun `a week adds up what was planned and recorded`() {
        val sessions = listOf(plan("a", monday), plan("b", monday + 2, minutes = 45), plan("c", monday + 3, status = Status.SKIPPED), plan("d", monday + 7))
        val recorded = listOf(done(monday), done(monday + 2)) + (1..4).map { done(monday - 7L * it, minutes = 20 * it) }
        val week = TrainingPlan.week(monday, monday + 3, sessions, recorded)
        assertEquals(75, week.plannedMinutes)
        assertEquals(80, week.recordedMinutes)
        assertEquals(2, week.workouts)
        assertEquals(2, week.restDays)
        assertEquals(50, week.usualMinutes)
        // Two weeks of history can't say what is usual over four.
        assertNull(TrainingPlan.week(monday, monday, sessions, listOf(done(monday), done(monday - 14))).usualMinutes)
    }

    @Test
    fun `repeats keep the weekday`() {
        var n = 0
        val all = TrainingPlan.repeated(plan("a", monday), 3) { "n${n++}" }
        assertEquals(listOf("a", "n0", "n1"), all.map { it.id })
        assertEquals(listOf(monday, monday + 7, monday + 14), all.map { it.day })
    }
}
