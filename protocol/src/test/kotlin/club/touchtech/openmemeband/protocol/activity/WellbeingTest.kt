package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.BreathPattern.Phase
import club.touchtech.openmemeband.protocol.features.Vibration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WellbeingTest {
    @Test
    fun `days with a symptom are compared by median and only with enough of both`() {
        val values = (1L..12L).associateWith { it.toDouble() }
        assertNull(Wellbeing.compare(values, setOf(1, 2)))
        assertNull(Wellbeing.compare(values, (1L..6L).toSet()))
        // Marked days without a value don't count towards either side.
        assertNull(Wellbeing.compare(values, setOf(1, 2, 99)))
        assertEquals(Wellbeing.Comparison(4, 8, 2.5, 8.5), Wellbeing.compare(values, setOf(1, 2, 3, 4)))
    }

    @Test
    fun `a tip is due from its review day until it is answered`() {
        val a = Wellbeing.Tip("a", "Walk", 10, 17)
        val b = Wellbeing.Tip("b", "Sleep", 5, 12)
        assertEquals(emptyList(), Wellbeing.due(listOf(a, b), 11))
        assertEquals(listOf(b, a), Wellbeing.due(listOf(a, b), 17))
        assertEquals(listOf(a), Wellbeing.due(listOf(a, b.copy(outcome = Wellbeing.Outcome.HELPED)), 17))
    }

    @Test
    fun `a pause covers both of its ends`() {
        val p = listOf(Wellbeing.Pause("p", 10, 12))
        assertEquals(listOf(false, true, true, true, false), (9L..13L).map { Wellbeing.isPaused(p, it) })
    }

    @Test
    fun `a breath goes through its phases and starts over`() {
        val box = BreathPattern.BOX
        assertEquals(BreathPattern.Step(Phase.IN, 4, 0f), box.at(0))
        assertEquals(BreathPattern.Step(Phase.IN, 2, 0.5f), box.at(2000))
        assertEquals(BreathPattern.Step(Phase.HOLD, 4, 1f), box.at(4000))
        assertEquals(BreathPattern.Step(Phase.OUT, 1, 0.25f), box.at(11_000))
        assertEquals(BreathPattern.Step(Phase.REST, 1, 0f), box.at(15_999))
        assertEquals(box.at(0), box.at(16_000))
        assertEquals(Phase.OUT, BreathPattern.LONG_OUT.at(4000).phase)
    }

    @Test
    fun `sessions end on a whole breath`() {
        for (p in BreathPattern.entries) for (s in listOf(60, 120, 180, 300)) {
            assertEquals(0, p.sessionSeconds(s) % p.cycleS)
            assertTrue(p.sessionSeconds(s) - s in 0 until p.cycleS)
        }
        assertFalse(BreathPattern.BOX.sessionSeconds(180) == 180)
    }

    @Test fun `the wrist leads each breath within its time and the band's limits`() {
        for (pattern in BreathPattern.entries) {
            val breathIn = pattern.wrist(Phase.IN)!!
            assertTrue(breathIn.size % 2 == 1, "ends on a tap, not on a pause")
            assertTrue(breathIn.sum() <= pattern.inS * 1000)
            val gaps = breathIn.filterIndexed { i, _ -> i % 2 == 1 }
            assertTrue(gaps.zipWithNext().all { (a, b) -> b < a }, "taps come closer together")
            Vibration.play(Vibration.alternating(breathIn))
            Vibration.play(Vibration.alternating(pattern.wrist(Phase.OUT)!!))
        }
        assertNull(BreathPattern.BOX.wrist(Phase.HOLD))
        assertNull(BreathPattern.BOX.wrist(Phase.REST))
    }
}
