package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.health.WeeklyExerciseStore.Answer
import club.touchtech.openmemeband.protocol.activity.RestingVo2.Exercise
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** How much exercise the person says that they get in a usual week. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class WeeklyExerciseStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val day = LocalDate.of(2026, 12, 25)

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `the last answer stands, with the day it was given`() {
        assertNull(WeeklyExerciseStore.answer(context))
        WeeklyExerciseStore.say(context, Exercise.LIGHT, day.minusDays(400))
        assertEquals(Answer(Exercise.LIGHT, day.minusDays(400)), WeeklyExerciseStore.answer(context))
        WeeklyExerciseStore.say(context, Exercise.TO_THREE_HOURS, day)
        assertEquals(Answer(Exercise.TO_THREE_HOURS, day), WeeklyExerciseStore.answer(context))
    }

    @Test
    fun `what isn't one of the answers is none`() {
        val file = File(context.filesDir, "weekly_exercise.json")
        for (text in listOf("""{"amount":"A_LOT","day":"2026-12-25"}""", """{"amount":"LIGHT"}""", """{"amount":"LIGHT","day":"ontem"}""", """{"day":"2026-12-25"}""")) {
            file.writeText(text)
            assertNull(text, WeeklyExerciseStore.answer(context))
        }
        // As it is written to the file, so that a constant given another name doesn't lose what people answered.
        file.writeText("""{"amount":"LIGHT","day":"2026-12-25"}""")
        assertEquals(Answer(Exercise.LIGHT, day), WeeklyExerciseStore.answer(context))
    }
}
