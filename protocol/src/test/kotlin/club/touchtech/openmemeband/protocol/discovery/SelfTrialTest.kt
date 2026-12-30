package club.touchtech.openmemeband.protocol.discovery

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelfTrialTest {
    private fun plan(seed: Long, blocks: Int = 8, phase: Int = 2) = SelfTrial.plan(NightMetric.SLEEP_MINUTES, 0, blocks, phase, seed)

    private fun outcome(plan: SelfTrial.Plan, r: Random, effect: Double, noise: Double = 1.0, carry: Double = 0.0): List<Reading> {
        val z = Noise.series(r, plan.nights.size, carry)
        return plan.nights.mapIndexed { i, n -> Reading(n.day, 430 + 45 * noise * z[i] + if (n.withFactor) effect else 0.0) }
    }

    @Test
    fun `every block has as many nights with the factor as without, in runs`() {
        val plan = plan(1)
        assertEquals(32, plan.nights.size)
        assertEquals((0L until 32L).toList(), plan.nights.map { it.day })
        plan.nights.groupBy { it.block }.values.forEach { block ->
            assertEquals(2, block.count { it.withFactor })
            assertEquals(block[0].withFactor, block[1].withFactor)
            assertEquals(block[2].withFactor, block[3].withFactor)
        }
        assertEquals(plan, plan(1))
        assertTrue((0L until 20L).map { s -> plan(s).nights.first().withFactor }.toSet().size == 2)
    }

    @Test
    fun `refuses a trial too short to answer or too long to keep`() {
        assertFailsWith<IllegalArgumentException> { plan(1, blocks = 5) }
        assertFailsWith<IllegalArgumentException> { plan(1, blocks = 13) }
        assertFailsWith<IllegalArgumentException> { plan(1, phase = 0) }
    }

    @Test
    fun `a factor that does nothing is not blamed or praised`() {
        for (blocks in listOf(6, 8, 12)) Noise.assertSilent { r ->
            val plan = plan(r.nextLong(), blocks)
            assertNotNull(SelfTrial.evaluate(plan, outcome(plan, r, 0.0, carry = 0.3))).answer in setOf(SelfTrial.Answer.RAISES, SelfTrial.Answer.LOWERS)
        }
    }

    @Test
    fun `finds a large effect and its size`() {
        var found = 0
        var held = 0
        repeat(100) {
            val plan = plan(it.toLong(), blocks = 10)
            val result = assertNotNull(SelfTrial.evaluate(plan, outcome(plan, Random(it), -70.0)))
            if (result.answer == SelfTrial.Answer.LOWERS) found++
            if (-70.0 in result.effect!!.low..result.effect.high) held++
        }
        assertTrue(found >= 90, "found $found of 100")
        assertTrue(held >= 90, "margin held $held of 100")
    }

    @Test
    fun `calm nights with no difference say the factor does not matter`() {
        val plan = plan(4, blocks = 10)
        assertEquals(SelfTrial.Answer.NO_REAL_DIFFERENCE, SelfTrial.evaluate(plan, outcome(plan, Random(4), 0.0, noise = 0.1)).answer)
    }

    @Test
    fun `what matters of the HRV goes by how much one has without the factor`() {
        fun result(usual: Int, less: Double): SelfTrial.Result {
            val plan = SelfTrial.plan(NightMetric.HRV, 0, blocks = 8, run = 2, seed = 1)
            return SelfTrial.evaluate(plan, plan.nights.map { Reading(it.day, usual * (1 + it.day % 3 / 100.0) * if (it.withFactor) 1 - less else 1.0) })
        }
        for (usual in listOf(20, 100)) {
            val lower = result(usual, less = 0.15)
            assertEquals(SelfTrial.Answer.LOWERS, lower.answer, "of $usual")
            assertEquals(usual * 0.101, lower.matters!!, usual * 0.001, "a tenth of what the nights without it had")
            assertEquals(SelfTrial.Answer.NO_REAL_DIFFERENCE, result(usual, less = 0.06).answer, "of $usual")
        }
    }

    @Test
    fun `wild nights with no difference say it does not know`() {
        val plan = plan(5, blocks = 6)
        assertEquals(SelfTrial.Answer.UNKNOWN, SelfTrial.evaluate(plan, outcome(plan, Random(5), 0.0, noise = 2.0)).answer)
    }

    @Test
    fun `lost nights drop out and too few whole blocks give no number`() {
        val plan = plan(6, blocks = 6)
        val all = outcome(plan, Random(6), -70.0)
        val oneLost = SelfTrial.evaluate(plan, all.drop(1))
        assertEquals(6, oneLost.blocks)
        assertEquals(23, oneLost.effect?.nights)
        val blockLost = SelfTrial.evaluate(plan, all.drop(4))
        assertEquals(SelfTrial.Answer.NOT_ENOUGH, blockLost.answer)
        assertNull(blockLost.effect)
        assertEquals(5, blockLost.blocks)
    }

    @Test
    fun `nights the plan was not followed stay in and are counted`() {
        val plan = plan(7)
        val all = outcome(plan, Random(7), -70.0)
        val result = SelfTrial.evaluate(plan, all, notFollowed = setOf(0L, 3L, 500L))
        assertEquals(2, result.notFollowed)
        assertEquals(SelfTrial.evaluate(plan, all).effect, result.effect)
    }
}
