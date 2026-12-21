package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.SportZones
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The JSON files of things the user entered: what is written comes back, and damage never erases them. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class UserFilesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `every zone version comes back`() {
        val first = SportZones.Version(1, 0, 10, SportZones.Method.RESERVE, listOf(100, 120, 140, 160, 175), 185, 60)
        val cleared = SportZones.Version(1, 50, 20, SportZones.Method.CUSTOM, null)
        SportZonesStore.add(context, first)
        SportZonesStore.add(context, cleared)
        assertEquals(listOf(first, cleared), SportZonesStore.all(context))
    }

    @Test
    fun `old dismissals are dropped`() {
        WorkoutSuggestionStore.dismiss(context, 100L..200L, 0)
        WorkoutSuggestionStore.dismiss(context, 1000L..1200L, 500)
        assertEquals(listOf(1000L..1200L), WorkoutSuggestionStore.dismissed(context))
    }

    @Test
    fun `a damaged file is set aside before anything is written over it`() {
        val file = File(context.filesDir, "sport_zones.json")
        file.writeText("{ half a fi")
        SportZonesStore.add(context, SportZones.Version(0, 0, 1, SportZones.Method.CUSTOM, listOf(90, 110, 130, 150, 170)))
        assertEquals(1, SportZonesStore.all(context).size)
        assertTrue(File(context.filesDir, "sport_zones.json.damaged").readText().startsWith("{ half"))
    }
}
