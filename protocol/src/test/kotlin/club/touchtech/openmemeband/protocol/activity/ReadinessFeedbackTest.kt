package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.Answer
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.Felt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadinessFeedbackTest {
    private val weights = Readiness.DEFAULT_WEIGHTS
    private fun parts(hrv: Int, sleep: Int, resting: Int = 75, load: Int = 90) =
        mapOf(Factor.HRV to hrv, Factor.SLEEP to sleep, Factor.RESTING_HR to resting, Factor.LOAD to load)

    @Test
    fun `someone who feels every bad night is offered more weight on sleep`() {
        val answers = (0L until 8).map { if (it % 2 == 0L) Answer(it, parts(85, 30), Felt.WORSE) else Answer(it, parts(75, 75, load = 75), Felt.SAME) }
        val p = assertNotNull(ReadinessFeedback.propose(answers, weights))
        assertEquals(Factor.SLEEP, p.to)
        assertEquals(4, p.disagreed)
        assertEquals(weights.values.sum(), p.weights.values.sum())
        assertEquals(weights.getValue(Factor.SLEEP) + 10, p.weights[Factor.SLEEP])
    }

    @Test
    fun `few answers or agreement change nothing`() {
        assertNull(ReadinessFeedback.propose((0L until 6).map { Answer(it, parts(85, 30), Felt.WORSE) }, weights))
        assertNull(ReadinessFeedback.propose((0L until 20).map { Answer(it, parts(85, 30), if (it < 3) Felt.WORSE else Felt.SAME) }, weights))
    }

    @Test
    fun `a disagreement no weight explains is left alone`() {
        // Every input says the same, so moving weight around can't change the number.
        assertNull(ReadinessFeedback.propose((0L until 10).map { Answer(it, parts(60, 60, 60, 60), Felt.WORSE) }, weights))
        // The same morning, felt both ways.
        assertNull(ReadinessFeedback.propose((0L until 10).map { Answer(it, parts(85, 30), if (it % 2 == 0L) Felt.WORSE else Felt.BETTER) }, weights))
    }

    @Test
    fun `no input is emptied`() {
        var w = weights
        val answers = (0L until 10).map { Answer(it, parts(85, 30), Felt.WORSE) }
        repeat(12) { ReadinessFeedback.propose(answers, w)?.let { w = it.weights } }
        assertTrue(w.values.all { it >= ReadinessFeedback.MIN_WEIGHT })
    }
}
