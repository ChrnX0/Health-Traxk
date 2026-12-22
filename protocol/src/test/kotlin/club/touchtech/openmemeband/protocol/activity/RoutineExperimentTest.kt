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

    @Test
    fun `names what else sets the groups apart and how much nights vary`() {
        val with = listOf(400, 420, 440, 460).mapIndexed { i, m -> RoutineExperiment.NightRow(m, null, setOf("caffeine", "stress"), 10L + i, weekend = i < 2) }
        val without = listOf(410, 430, 450, 470).mapIndexed { i, m -> RoutineExperiment.NightRow(m, null, emptySet(), 20L + i, weekend = i < 2) }
        val result = RoutineExperiment.evaluate("caffeine", with + without)
        assertEquals(30, result.withSpreadMinutes)
        assertEquals(-10, result.durationDeltaMinutes)
        assertEquals(true, result.withinVariation)
        assertEquals(listOf(RoutineExperiment.Confounder("stress", 1.0, 0.0)), result.confounders)
        assertEquals(listOf(13L, 12L, 11L, 10L), result.withDays)
        val weekends = RoutineExperiment.evaluate("caffeine", with.map { it.copy(weekend = true, factors = setOf("caffeine")) } + without.map { it.copy(weekend = false) })
        assertEquals(listOf(null), weekends.confounders.map { it.key })
    }
}
