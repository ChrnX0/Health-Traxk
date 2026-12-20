package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkoutComparisonTest {
    @Test
    fun `matches most recent same-sport workout within distance tolerance`() {
        val current = WorkoutComparison.Entry(
            start = 3000L,
            sport = 1,
            durationSeconds = 1800,
            distanceMeters = 5000,
            avgPaceSecondsPerKm = 360,
            avgHr = 152,
        )
        val history = listOf(
            WorkoutComparison.Entry(1000L, sport = 1, durationSeconds = 1900, distanceMeters = 5100, avgPaceSecondsPerKm = 372, avgHr = 155),
            WorkoutComparison.Entry(2000L, sport = 1, durationSeconds = 1850, distanceMeters = 5050, avgPaceSecondsPerKm = 366, avgHr = 154),
            WorkoutComparison.Entry(2500L, sport = 2, durationSeconds = 1800, distanceMeters = 5000, avgPaceSecondsPerKm = 360, avgHr = 140),
            WorkoutComparison.Entry(2600L, sport = 1, durationSeconds = 3600, distanceMeters = 10000, avgPaceSecondsPerKm = 360, avgHr = 150),
        )
        val cmp = WorkoutComparison.compareWithPrevious(current, history)!!
        assertEquals(2000L, cmp.previousStart)
        assertEquals(-50, cmp.distanceDeltaMeters)
        assertEquals(-50, cmp.durationDeltaSeconds)
        assertEquals(-6, cmp.paceDeltaSecondsPerKm)
        assertEquals(-2, cmp.avgHrDeltaBpm)
    }

    @Test
    fun `matches indoor workouts without distance by similar duration`() {
        val current = WorkoutComparison.Entry(2000L, sport = 9, durationSeconds = 2400, distanceMeters = null, avgPaceSecondsPerKm = null, avgHr = 128)
        val history = listOf(
            WorkoutComparison.Entry(1000L, sport = 9, durationSeconds = 2200, distanceMeters = null, avgPaceSecondsPerKm = null, avgHr = 122),
        )
        val cmp = WorkoutComparison.compareWithPrevious(current, history)!!
        assertEquals(1000L, cmp.previousStart)
        assertNull(cmp.distanceDeltaMeters)
        assertEquals(200, cmp.durationDeltaSeconds)
        assertEquals(6, cmp.avgHrDeltaBpm)
    }

    @Test
    fun `returns null when no comparable earlier workout exists`() {
        val current = WorkoutComparison.Entry(2000L, sport = 1, durationSeconds = 1800, distanceMeters = 5000, avgPaceSecondsPerKm = 360, avgHr = 150)
        assertNull(WorkoutComparison.compareWithPrevious(current, emptyList()))
    }
}
