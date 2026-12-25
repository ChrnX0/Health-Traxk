package club.touchtech.openmemeband.health

import android.content.Context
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

/** How many repetitions the person goes for in each set of an exercise. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RepGoalsStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun goal(exercise: String): Int? = RepGoalsStore.chosen(context)[StrengthLog.key(exercise)]

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `each exercise keeps its goal until it has another or none`() {
        assertNull(goal("Supino reto"))
        RepGoalsStore.choose(context, "Supino reto ", 10)
        RepGoalsStore.choose(context, "Rosca direta", 12)
        assertEquals(10, goal(" supino RETO"))
        RepGoalsStore.choose(context, "SUPINO RETO", 8)
        assertEquals(8, goal("Supino reto"))
        RepGoalsStore.choose(context, "Supino reto", null)
        assertNull(goal("Supino reto"))
        assertEquals(12, goal("Rosca direta"))
    }

    @Test
    fun `what can't be a goal is left out and the others are read`() {
        File(context.filesDir, "rep_goals.json").writeText(
            """{"goals":[{"exercise":"Supino","reps":0},{"exercise":"Remada"},{"reps":8},{"exercise":"Terra","reps":"cinco"},"Rosca",{"exercise":"Agachamento","reps":6}]}""",
        )
        listOf("Supino", "Remada", "Terra", "Rosca").forEach { assertNull(it, goal(it)) }
        assertEquals(6, goal("Agachamento"))
    }
}
