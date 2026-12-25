package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.RestTimes.Choice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** How long the person rests between sets, as they chose it. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RestTimesStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun rest(exercise: String, warmUp: Boolean = false) = RestTimes.after(RestTimesStore.choices(context), exercise, warmUp)

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `each exercise keeps the rest chosen for it, and its warm-ups another`() {
        RestTimesStore.choose(context, "Supino reto ", warmUp = false, seconds = 180)
        RestTimesStore.choose(context, "Supino reto", warmUp = true, seconds = 60)
        RestTimesStore.choose(context, "Rosca direta", warmUp = false, seconds = 120)
        assertEquals(180, rest("supino RETO"))
        assertEquals(60, rest("Supino reto", warmUp = true))
        assertEquals("the last one chosen for another", 120, rest("Agachamento"))
        RestTimesStore.choose(context, "SUPINO RETO", warmUp = false, seconds = 90)
        assertEquals(90, rest("Supino reto"))
        assertEquals("now it is the last one", 90, rest("Agachamento"))
        assertEquals(3, RestTimesStore.choices(context).size)
    }

    @Test
    fun `the end of a rest is told until that is switched off, and the rests stay as they were chosen`() {
        assertTrue(RestTimesStore.tells(context))
        RestTimesStore.choose(context, "Supino reto", warmUp = false, seconds = 180)
        RestTimesStore.setTells(context, false)
        assertFalse(RestTimesStore.tells(context))
        RestTimesStore.choose(context, "Rosca direta", warmUp = false, seconds = 60)
        assertFalse("a rest chosen switches nothing on", RestTimesStore.tells(context))
        RestTimesStore.setTells(context, true)
        assertTrue(RestTimesStore.tells(context))
        assertEquals(listOf(180, 60), RestTimesStore.choices(context).map { it.seconds })
    }

    @Test
    fun `what can't be a rest is left out and the others are read`() {
        File(context.filesDir, "rest_times.json").writeText(
            """{"times":[{"exercise":"Supino","warmUp":true,"seconds":150},{"exercise":"Sem tempo"},{"exercise":"Nenhum","seconds":0},{"exercise":"Para sempre","seconds":901},
                {"seconds":60},{"exercise":"Em palavras","seconds":"muito"},"Remada",{"exercise":"Rosca","seconds":900}]}""",
        )
        assertEquals(listOf(Choice("Supino", warmUp = true, seconds = 150), Choice("Rosca", warmUp = false, seconds = 900)), RestTimesStore.choices(context))
        assertTrue(RestTimesStore.tells(context))
    }
}
