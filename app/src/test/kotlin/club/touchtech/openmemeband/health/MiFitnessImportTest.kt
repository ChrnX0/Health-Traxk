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

    /** The export has every night there was, also the false one that its owner took out of the app. */
    @Test
    fun `a night deleted here doesn't come back with the export, as the preview says`() {
        val bed = day + 80_000
        val file = zip(
            "hlth_center_fitness_data",
            "Uid,Sid,Key,Time,Value,UpdateTime\n" +
                "1,2,sleep,$bed,${json("bedtime" to bed, "wake_up_time" to bed + 20_000, "duration" to 333, "sleep_deep_duration" to 90, "sleep_light_duration" to 243)},$bed\n",
        )
        run { start(listOf(file), CharArray(0)) {} }
        assertEquals(1, store.deleteSleepRange(day, day + 200_000))
        assertFalse(run { audit(listOf(file), CharArray(0)) }.audit!!.hasPending)
        assertEquals("nothing left to add", app.getString(R.string.traxk_import_empty), run { start(listOf(file), CharArray(0)) {} }.result)
        assertEquals(emptyList<HealthStore.Sleep>(), store.sleeps(day, day + 200_000))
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

    @Test
    fun `a day that only has its resting pulse is offered the others of the day`() {
        val file = zip(
            "hlth_center_aggregated_fitness_data",
            "Uid,Sid,Tag,Key,Time,Value,UpdateTime\n" +
                "1,2,daily_report,heart_rate,$day,${json("avg_hr" to 70, "min_hr" to 48, "max_hr" to 140, "avg_rhr" to 55)},$day\n",
        )
        store.putSummary(DailySummary(day, 0, restingHr = 52), day + 40_000)
        assertTrue("the file knows more of the day", run { audit(listOf(file), CharArray(0)) }.audit!!.hasPending)
        run { start(listOf(file), CharArray(0)) {} }
        val stored = store.summary(day, day + 86_400)!!
        assertEquals(listOf(52, 70, 48, 140), listOf(stored.restingHr, stored.avgHr, stored.minHr, stored.maxHr))
        assertFalse(run { audit(listOf(file), CharArray(0)) }.audit!!.hasPending)
    }

    private fun sleep(start: Long, end: Long, vararg more: Pair<String, Number>) =
        "1,2,sleep,$start,${json("bedtime" to start, "wake_up_time" to end, "sleep_light_duration" to (end - start) / 60, *more)},$start\n"

    private fun nights(vararg rows: String) = zip("hlth_center_fitness_data", "Uid,Sid,Key,Time,Value,UpdateTime\n" + rows.joinToString(""))

    @Test
    fun `of two records of one night the longer stays, however often and in whatever order they come`() {
        val bed = day + 80_000
        val rows = arrayOf(sleep(bed, bed + 20_000), sleep(bed + 1_800, bed + 19_000))
        for (file in listOf(nights(*rows), nights(*rows.reversedArray()))) {
            close()
            open()
            val promised = run { audit(listOf(file), CharArray(0)) }.audit!!
            assertEquals("one night of the two rows", 1 to 1, promised.pendingRecords to promised.duplicateRecords)
            val told = run { start(listOf(file), CharArray(0)) {} }.result!!
            assertTrue(told, told.contains(app.resources.getQuantityString(R.plurals.traxk_import_nights, 1, 1)))
            assertEquals(listOf(bed to bed + 20_000), store.sleeps(day, day + 200_000).map { it.start to it.end })
            assertFalse("nothing left to add", run { audit(listOf(file), CharArray(0)) }.audit!!.hasPending)
        }
    }

    @Test
    fun `scores for nights already here are told as brought`() {
        val bed = day + 80_000
        run { start(listOf(nights(sleep(bed, bed + 20_000))), CharArray(0)) {} }
        val scores = zip(
            "hlth_center_aggregated_fitness_data",
            "Uid,Sid,Tag,Key,Time,Value,UpdateTime\n1,2,daily_report,sleep,$day,\"{\"\"sleep_score\"\":81,\"\"segment_details\"\":[{\"\"bedtime\"\":$bed,\"\"duration\"\":333}]}\",$day\n",
        )
        assertTrue(run { audit(listOf(scores), CharArray(0)) }.audit!!.hasPending)
        val told = run { start(listOf(scores), CharArray(0)) {} }.result
        assertEquals(listOf(81), store.sleeps(day, day + 200_000).map { it.score })
        assertFalse("it brought a score, and it said \"$told\"", told == app.getString(R.string.traxk_import_empty))

        // A longer record of the same night takes over its score, so there is only the night to bring.
        val longer = listOf(scores, nights(sleep(bed, bed + 21_000)))
        assertEquals(1, run { audit(longer, CharArray(0)) }.audit!!.pendingRecords)
        run { start(longer, CharArray(0)) {} }
        assertEquals(listOf(bed + 21_000 to 81), store.sleeps(day, day + 200_000).map { it.end to it.score })
    }

    /** The band was set to another zone when it began that day. */
    @Test
    fun `a day that began at another hour for the band is still the same one`() {
        val file = zip(
            "hlth_center_aggregated_fitness_data",
            "Uid,Sid,Tag,Key,Time,Value,UpdateTime\n1,2,daily_report,steps,$day,${json("steps" to 8_412)},$day\n",
        )
        store.putSummary(DailySummary(day + 3_600, 0, steps = 8_412), day + 40_000)
        assertFalse(run { audit(listOf(file), CharArray(0)) }.audit!!.hasPending)
        assertEquals(app.getString(R.string.traxk_import_empty), run { start(listOf(file), CharArray(0)) {} }.result)
    }

    @Test
    fun `a workout deleted here isn't told as one of the history`() {
        val start = day + 30_000
        val file = zip(
            "hlth_center_sport_record",
            "Uid,Sid,Key,Time,Category,Value,UpdateTime\n" +
                "1,2,outdoor_running,$start,running,${json("start_time" to start, "end_time" to start + 1_800, "duration" to 1_800, "sport_type" to 1)},$start\n",
        )
        run { start(listOf(file), CharArray(0)) {} }
        assertTrue(run { start(listOf(file), CharArray(0)) {} }.result!!.contains(app.getString(R.string.traxk_import_duplicates, 1)))
        store.deleteWorkoutsRange(day, day + 86_400)
        assertEquals(app.getString(R.string.traxk_import_empty), run { start(listOf(file), CharArray(0)) {} }.result)
    }
}
