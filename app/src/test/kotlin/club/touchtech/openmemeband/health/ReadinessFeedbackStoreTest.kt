package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.Felt
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the user said of the recovery score, and the weights that came of it. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ReadinessFeedbackStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val outcome get() = ReadinessFeedbackStore.outcome(context)

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    private fun score(vararg parts: Pair<Factor, Int>) = Readiness.Score(75, Readiness.Level.READY, parts.map { (f, n) -> Readiness.Part(f, n, Readiness.DEFAULT_WEIGHTS.getValue(f)) }, null)

    /** Two weeks from [first] on in which each short night was felt, and only those. */
    private fun shortNightsFelt(first: Long = 0) = (0L until 14).forEach {
        val short = it in setOf(2L, 3L, 4L, 8L, 11L, 13L)
        val score = score(Factor.HRV to 75, Factor.SLEEP to if (short) 30 else 75, Factor.RESTING_HR to 75, Factor.LOAD to 75)
        ReadinessFeedbackStore.setAnswer(context, first + it, score, if (short) Felt.WORSE else Felt.SAME)
    }

    @Test
    fun `short nights that were felt bring an offer, until it is answered`() {
        assertEquals(14, outcome.missing)
        shortNightsFelt()
        val offer = outcome.offer!!
        assertEquals(Factor.SLEEP, offer.to)
        ReadinessFeedbackStore.turnDown(context, 13)
        assertNull(outcome.offer)
        assertEquals("the answers so far aren't brought up again", 14, outcome.missing)
        assertEquals("but they are what was said", Felt.WORSE, ReadinessFeedbackStore.answer(context, 13))
        ReadinessFeedbackStore.setWeights(context, offer.weights, 13)
        assertEquals(offer.weights, ReadinessFeedbackStore.weights(context))
        shortNightsFelt(first = 14)
        assertEquals("the days after it count again", 14, outcome.looked)
        ReadinessFeedbackStore.setWeights(context, null, 27)
        assertEquals(Readiness.DEFAULT_WEIGHTS, ReadinessFeedbackStore.weights(context))
    }

    @Test
    fun `an answer can be changed and taken back`() {
        val score = score(Factor.HRV to 85, Factor.SLEEP to 30)
        ReadinessFeedbackStore.setAnswer(context, 5, score, Felt.WORSE)
        ReadinessFeedbackStore.setAnswer(context, 5, score, Felt.SAME)
        assertEquals(Felt.SAME, ReadinessFeedbackStore.answer(context, 5))
        assertEquals("one morning, one answer", 13, outcome.missing)
        ReadinessFeedbackStore.setAnswer(context, 5, score, null)
        assertNull(ReadinessFeedbackStore.answer(context, 5))
        assertEquals(14, outcome.missing)
    }

    @Test
    fun `nothing that was said is thrown away, however long ago`() {
        val score = score(Factor.HRV to 85, Factor.SLEEP to 80)
        (0L until 400).forEach { ReadinessFeedbackStore.setAnswer(context, it, score, Felt.BETTER) }
        assertEquals(Felt.BETTER, ReadinessFeedbackStore.answer(context, 0))
        assertEquals(3 * 112 + 56, outcome.looked)
    }

    @Test
    fun `what was said of a score worked out in another way tells nothing of today's weights`() {
        // As earlier versions wrote it: with nothing on how the parts were worked out, and then from a variability with the band's own error in it.
        for (account in listOf(null, 2)) {
            shortNightsFelt()
            assertNotNull(outcome.offer)
            val file = File(context.filesDir, "readiness_feedback.json")
            val root = JSONObject(file.readText())
            val answers = root.getJSONArray("answers")
            (0 until answers.length()).forEach { answers.getJSONObject(it).put("account", account) }
            file.writeText(root.toString())
            assertNull(outcome.offer)
            assertEquals(14, outcome.missing)
            assertEquals("it is still the answer of that day", Felt.WORSE, ReadinessFeedbackStore.answer(context, 13))
        }
    }

    @Test
    fun `an input that is left out is offered no weight and gives none`() {
        shortNightsFelt()
        assertEquals(Factor.SLEEP, outcome.offer?.to)
        GuidancePrefs.changeLeftOut(context) { setOf(Factor.SLEEP) }
        assertNull("nothing else tells those nights from the others", outcome.offer)
        assertEquals(14, outcome.looked)
        // With the HRV alone there is nothing to weigh.
        GuidancePrefs.changeLeftOut(context) { setOf(Factor.SLEEP, Factor.RESTING_HR, Factor.LOAD) }
        assertEquals(0, outcome.looked)
        // Back again, and nothing of what was said is lost.
        GuidancePrefs.changeLeftOut(context) { emptySet() }
        assertEquals(Factor.SLEEP, outcome.offer?.to)
    }

    @Test
    fun `weights that can't be are the standard ones`() {
        File(context.filesDir, "readiness_feedback.json").writeText("""{"weights":{"HRV":0,"SLEEP":60,"RESTING_HR":20,"LOAD":20},"answers":[{"day":1},"x",{"day":2,"felt":"SAME"}]}""")
        assertEquals(Readiness.DEFAULT_WEIGHTS, ReadinessFeedbackStore.weights(context))
        assertNull(ReadinessFeedbackStore.answer(context, 1))
        assertEquals(Felt.SAME, ReadinessFeedbackStore.answer(context, 2))
        assertEquals(14, outcome.missing)
    }
}
