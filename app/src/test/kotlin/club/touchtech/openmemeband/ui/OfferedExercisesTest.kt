package club.touchtech.openmemeband.ui

import android.app.Application
import android.content.res.Configuration
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles
import club.touchtech.openmemeband.protocol.activity.ExerciseNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class OfferedExercisesTest {
    private fun names(language: String): List<String> {
        val app: Application = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        return app.createConfigurationContext(config).resources.getStringArray(R.array.exercise_names).toList()
    }

    @Test
    fun `the app knows what each name it offers trains, and offers none twice`() {
        for (language in listOf("en", "pt-BR")) {
            val names = names(language)
            assertEquals(language, emptyList<String>(), names.filter { ExerciseMuscles.of(it) == null })
            assertEquals(language, names, ExerciseNames.offered("", emptyList(), names, count = names.size))
            assertTrue("$language: ${names.size}", names.size > 90)
        }
        assertEquals("Supino reto", names("pt-BR").first())
        assertEquals("Bench press", names("en").first())
    }
}
