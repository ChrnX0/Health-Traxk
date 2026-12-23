package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
import java.util.zip.ZipFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What goes out when someone exports their own data. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthDataExportTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun open() {
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun csv(): Map<String, List<String>> {
        val zip = File(folder.root, "health.zip").also { HealthDataExport.writeCsv(store, it) }
        return ZipFile(zip).use { z ->
            z.entries().asSequence().associate { e ->
                e.name.removeSuffix(".csv") to z.getInputStream(e).bufferedReader().readText().split("\r\n").dropLast(1)
            }
        }
    }

    @Test
    fun `no table of the person's data is left out`() = assertEquals(HealthStore.EXPORT_TABLES, csv().keys)

    @Test
    fun `a workout's other fields go out with their names, and a number where there is none`() {
        store.putWorkoutFields(1_795_212_600, mapOf(5 to 4_321L, 25 to 3.5f, 28 to 9L))
        assertEquals(
            listOf("workout,field,value,field_name", "1795212600,5,4321,distance_m", "1795212600,25,3.5,aerobic_effect", "1795212600,28,9,"),
            csv().getValue("workout_fields").map { it.substringAfter(',') },
        )
    }
}
