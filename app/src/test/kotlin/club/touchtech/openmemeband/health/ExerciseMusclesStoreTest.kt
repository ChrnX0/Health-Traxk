package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles.Trained
import club.touchtech.openmemeband.protocol.activity.Muscle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the person says that an exercise trains. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ExerciseMusclesStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val chosen get() = ExerciseMusclesStore.chosen(context)

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `an exercise is one whatever the case of its name, and what was said of it can be undone`() {
        ExerciseMusclesStore.change(context, "Coisa nova ") { it.toggled(Muscle.CALVES, helps = false) }
        ExerciseMusclesStore.change(context, "coisa NOVA") { it.toggled(Muscle.ABS, helps = true) }
        ExerciseMusclesStore.change(context, "Outra") { it.toggled(Muscle.BACK, helps = false) }
        assertEquals(mapOf("coisa nova" to Trained(setOf(Muscle.CALVES), setOf(Muscle.ABS)), "outra" to Trained(setOf(Muscle.BACK))), chosen)
        ExerciseMusclesStore.undo(context, " Coisa Nova")
        assertEquals(setOf("outra"), chosen.keys)
    }

    @Test
    fun `a change starts from what the app says, and is no choice once it says the same`() {
        ExerciseMusclesStore.change(context, "Supino") { it.toggled(Muscle.TRICEPS, helps = true) }
        assertEquals(mapOf("supino" to Trained(setOf(Muscle.CHEST), setOf(Muscle.SHOULDERS))), chosen)
        ExerciseMusclesStore.change(context, "supino") { it.toggled(Muscle.TRICEPS, helps = true) }
        assertEquals(emptyMap<String, Trained>(), chosen)
    }

    @Test
    fun `that an exercise trains none of the muscles is an answer`() {
        repeat(2) { ExerciseMusclesStore.change(context, "Coisa nova") { it.toggled(Muscle.CALVES, helps = false) } }
        assertEquals(mapOf("coisa nova" to Trained(emptySet())), chosen)
        ExerciseMusclesStore.change(context, "Corda naval") { ExerciseMuscles.of("Supino")!! }
        assertEquals(ExerciseMuscles.of("Supino"), chosen["corda naval"])
    }

    @Test
    fun `a muscle from a newer version is left out and the rest is read`() {
        File(context.filesDir, "exercise_muscles.json").writeText(
            """{"exercises":[{"name":"Coisa nova","main":["CHEST","SOMETHING_ELSE"],"help":[]},{"main":["CHEST"]},{"name":"Só ajuda","help":["ABS"]}]}""",
        )
        assertEquals(mapOf("coisa nova" to Trained(setOf(Muscle.CHEST)), "só ajuda" to Trained(emptySet(), setOf(Muscle.ABS))), chosen)
    }
}
