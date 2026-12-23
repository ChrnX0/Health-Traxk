package club.touchtech.openmemeband.health

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DailySummary
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the import and its preview tell the user, against what ends up stored. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MiFitnessImportTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val day = LocalDate.now().minusDays(2).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    private val minute = day + 12 * 3_600

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        store = HealthStore(app)
    }

    @After
    fun close() = store.close()

    private fun zip(table: String, csv: String): Uri {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("x_$table.csv"))
                z.write(csv.toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        return Uri.parse("content://test/$table").also {
            shadowOf(app.contentResolver).registerInputStreamSupplier(it) { ByteArrayInputStream(bytes) }
        }
    }

    private fun json(vararg fields: Pair<String, Number>) = fields.joinToString(",", "\"{", "}\"") { (k, v) -> "\"\"$k\"\":$v" }

    private fun run(block: MiFitnessImport.() -> Unit): MiFitnessImport.State {
        val import = MiFitnessImport(app, store, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        import.block()
        repeat(400) {
            val state = import.state.value
            if (!state.running && state != MiFitnessImport.State()) return state
            Thread.sleep(25)
        }
        error("still at ${import.state.value}")
    }

    @Test
    fun `the result counts the minutes that gained something, once each`() {
        val file = zip(
            "hlth_center_fitness_data",
            "Uid,Sid,Key,Time,Value,UpdateTime\n" +
                "1,2,heart_rate,$minute,${json("time" to minute, "bpm" to 61, "type" to 0)},$minute\n" +
                "1,2,steps,$minute,${json("time" to minute, "steps" to 42, "distance" to 30, "calories" to 1.5)},$minute\n",
        )
        val done = app.getString(R.string.traxk_import_done, app.resources.getQuantityString(R.plurals.traxk_import_minutes, 1, 1))
        assertEquals(done, run { start(listOf(file), CharArray(0)) {} }.result)
        assertEquals(42, store.minutes(minute, minute + 60).single().steps)
        assertEquals("nothing left to add", app.getString(R.string.traxk_import_empty), run { start(listOf(file), CharArray(0)) {} }.result)
    }

    @Test
    fun `a night keeps its score when the totals come before it`() {
        val bed = day + 80_000
        val totals = "Uid,Sid,Tag,Key,Time,Value,UpdateTime\n" +
            "1,2,daily_report,sleep,$day,\"{\"\"sleep_score\"\":81,\"\"segment_details\"\":[{\"\"bedtime\"\":$bed,\"\"wake_up_time\"\":${bed + 20_000}}]}\",$day\n"
        val nights = "Uid,Sid,Key,Time,Value,UpdateTime\n" +
            "1,2,sleep,$bed,${json("bedtime" to bed, "wake_up_time" to bed + 20_000, "duration" to 333, "sleep_deep_duration" to 90, "sleep_light_duration" to 243)},$bed\n"
        run { start(listOf(zip("hlth_center_aggregated_fitness_data", totals), zip("hlth_center_fitness_data", nights)), CharArray(0)) {} }
        assertEquals(81, store.sleeps(day, day + 200_000).single().score)
    }

    @Test
    fun `the preview offers a day the file knows more of`() {
        val file = zip(
            "hlth_center_aggregated_fitness_data",
            "Uid,Sid,Tag,Key,Time,Value,UpdateTime\n" +
                "1,2,daily_report,steps,$day,${json("steps" to 8_412, "distance" to 6_050, "calories" to 310)},$day\n",
        )
        store.putSummary(DailySummary(day, 0, steps = 1_200, activeKcal = 20), day + 40_000)
        assertTrue(run { audit(listOf(file), CharArray(0)) }.audit!!.hasPending)
        run { start(listOf(file), CharArray(0)) {} }
        assertEquals(8_412, store.summary(day, day + 86_400)!!.steps)
        assertFalse(run { audit(listOf(file), CharArray(0)) }.audit!!.hasPending)
    }
}
