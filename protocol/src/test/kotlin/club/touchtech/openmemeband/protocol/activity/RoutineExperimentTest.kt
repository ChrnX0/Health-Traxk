package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RoutineExperimentTest {
    @Test
    fun `evaluates preliminary evidence strength and deltas`() {
        val nights = listOf(
            RoutineExperiment.NightRow(400, 2, setOf("caffeine")),
            RoutineExperiment.NightRow(410, 3, setOf("caffeine")),
            RoutineExperiment.NightRow(420, 3, setOf("caffeine")),
            RoutineExperiment.NightRow(460, 4, emptySet()),
            RoutineExperiment.NightRow(470, 5, emptySet()),
            RoutineExperiment.NightRow(480, 4, emptySet()),
        )
        val result = RoutineExperiment.evaluate("caffeine", nights)
        assertEquals(3, result.withCount)
        assertEquals(3, result.withoutCount)
        assertEquals(410, result.withMedianMinutes)
        assertEquals(470, result.withoutMedianMinutes)
        assertEquals(-60, result.durationDeltaMinutes)
        assertEquals(RoutineExperiment.Strength.PRELIMINARY, result.strength)
        assertEquals(-1.666, result.qualityDelta!!, 0.01)
    }

    @Test
    fun `marks insufficient evidence when either group has fewer than 3 nights`() {
        val nights = listOf(
            RoutineExperiment.NightRow(420, 3, setOf("stress")),
            RoutineExperiment.NightRow(470, 4, emptySet()),
            RoutineExperiment.NightRow(480, 4, emptySet()),
        )
        val result = RoutineExperiment.evaluate("stress", nights)
        assertEquals(RoutineExperiment.Strength.INSUFFICIENT, result.strength)
        assertNull(result.durationDeltaMinutes)
        assertNull(result.qualityDelta)
    }

    @Test
    fun `marks moderate evidence when both groups have at least 7 nights`() {
        val withRows = (1..7).map { RoutineExperiment.NightRow(430, 3, setOf("screen")) }
        val withoutRows = (1..7).map { RoutineExperiment.NightRow(460, 4, emptySet()) }
        val result = RoutineExperiment.evaluate("screen", withRows + withoutRows)
        assertEquals(RoutineExperiment.Strength.MODERATE, result.strength)
        assertEquals(-30, result.durationDeltaMinutes)
    }
}
