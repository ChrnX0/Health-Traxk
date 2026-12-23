package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FitnessFatigueTest {
    private fun close(expected: Double, actual: Double, tolerance: Double = 1e-9) =
        assertTrue(abs(expected - actual) < tolerance, "expected $expected, got $actual")

    @Test
    fun theFirstDaysDontPassAsAJumpFromNothing() {
        // What came before the first day isn't known, so it can't be taken for rest.
        val days = FitnessFatigue.series(List(60) { 100 })
        days.forEach {
            close(100.0, it.fitness, 1e-6)
            close(100.0, it.fatigue, 1e-6)
        }
        assertEquals(FitnessFatigue.Zone.NEUTRAL, FitnessFatigue.zone(days[41].fitness, days[41].form))
    }

    @Test
    fun aWeekOfHarderTrainingStillShowsAsFatigue() {
        val last = FitnessFatigue.series(List(42) { 50 } + List(7) { 120 }).last()
        assertEquals(FitnessFatigue.Zone.OVERREACHING, FitnessFatigue.zone(last.fitness, last.form))
    }

    @Test
    fun aDayWithoutReadingsIsNotARestDay() {
        val before = FitnessFatigue.series(List(50) { 80 }).last()
        val gap = FitnessFatigue.series(List(50) { 80 } + List(7) { null }).last()
        close(before.fitness, gap.fitness, 1e-6)
        close(before.fatigue, gap.fatigue, 1e-6)
        val rested = FitnessFatigue.series(List(50) { 80 } + List(7) { 0 }).last()
        assertTrue(rested.fatigue < gap.fatigue)
    }

    @Test
    fun steadyLoadSettlesAtThatLoad() {
        val last = FitnessFatigue.series(List(1000) { 60 }).last()
        close(60.0, last.fitness, 1e-3)
        close(60.0, last.fatigue, 1e-3)
        close(0.0, last.form, 1e-3)
    }

    @Test
    fun restDaysClearFatigueFasterThanFitness() {
        val days = FitnessFatigue.series(List(60) { 80 } + List(7) { 0 })
        val before = days[59]
        val after = days.last()
        assertTrue(after.fatigue / before.fatigue < after.fitness / before.fitness)
        assertTrue(after.form > 0, "a rest week makes you fresh")
    }

    @Test
    fun emptyHistoryGivesNoDays() {
        assertEquals(emptyList(), FitnessFatigue.series(emptyList()))
    }

    @Test
    fun zonesFollowFormAsAShareOfFitness() {
        assertEquals(FitnessFatigue.Zone.FRESH_DETRAINING, FitnessFatigue.zone(50.0, 15.0))
        assertEquals(FitnessFatigue.Zone.FRESH, FitnessFatigue.zone(50.0, 5.0))
        assertEquals(FitnessFatigue.Zone.NEUTRAL, FitnessFatigue.zone(50.0, 0.0))
        assertEquals(FitnessFatigue.Zone.NEUTRAL, FitnessFatigue.zone(50.0, -5.0))
        assertEquals(FitnessFatigue.Zone.BUILDING, FitnessFatigue.zone(50.0, -10.0))
        assertEquals(FitnessFatigue.Zone.OVERREACHING, FitnessFatigue.zone(50.0, -20.0))
        assertNull(FitnessFatigue.zone(0.5, 0.0))
    }
}
