package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.health.CompetedLiftStore.Answer
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Which of the lifts that people compete in the person says that an exercise is, or that it is none. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CompetedLiftStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun said(exercise: String): Answer? = CompetedLiftStore.said(context)[StrengthLog.key(exercise)]

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `an answer holds until there is another, and none of them is one too`() {
        assertNull(said("Supino"))
        CompetedLiftStore.say(context, "Supino ", Lift.BENCH_PRESS)
        CompetedLiftStore.say(context, "Agachamento", Lift.SQUAT)
        assertEquals(Answer(Lift.BENCH_PRESS), said(" SUPINO"))
        CompetedLiftStore.say(context, "supino", null)
        assertEquals(Answer(null), said("Supino"))
        assertEquals(Answer(Lift.SQUAT), said("Agachamento"))
    }

    @Test
    fun `what isn't an answer is left out and the others are read`() {
        // As it is written to the file, so that a constant given another name doesn't lose what people answered.
        File(context.filesDir, "competed_lifts.json").writeText(
            """{"exercises":[{"exercise":"Supino","lift":"BENCH_PRESS"},{"exercise":"Agachamento","lift":"SQUAT"},{"exercise":"Terra","lift":"DEADLIFT"},""" +
                """{"exercise":"Supino com pausa","lift":"NONE"},{"exercise":"Remada","lift":"ROW"},{"exercise":"Rosca"},{"lift":"SQUAT"},"Leg press"]}""",
        )
        assertEquals(
            mapOf("Supino" to Answer(Lift.BENCH_PRESS), "Agachamento" to Answer(Lift.SQUAT), "Terra" to Answer(Lift.DEADLIFT), "Supino com pausa" to Answer(null))
                .mapKeys { StrengthLog.key(it.key) },
            CompetedLiftStore.said(context),
        )
    }
}
