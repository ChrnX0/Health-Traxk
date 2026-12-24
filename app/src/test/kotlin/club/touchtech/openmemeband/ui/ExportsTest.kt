package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.content.Intent
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.SleepMarksStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipFile

/** What leaves the app in a file is what its pages show: the same day, the same night and the same workout. */
class ExportsTest : InTheMorning() {
    private val zone get() = ZoneId.systemDefault()
    private val offset get() = zone.rules.getOffset(Instant.now()).totalSeconds

    private fun put(table: String, vararg values: Pair<String, Long>) {
        store.writableDatabase.insertOrThrow(table, null, ContentValues().apply { values.forEach { (k, v) -> put(k, v) } })
    }

    /** Half an hour of strength yesterday morning, with nothing of its own but the totals, as Mi Fitness exports one. The pulse is in the day's minutes. */
    private fun imported(vararg more: Pair<String, Long>): Long {
        val start = at("06:00", 1)
        put("workouts", "start" to start, "end_ts" to start + 1_800, "tz" to offset.toLong(), "sport" to 308, "file_subtype" to 8, "duration_s" to 1_800, "kcal" to 240, *more)
        store.putMinutes(offset, List(31) { MinuteSample(start + it * 60L, heartRate = 120 + it) })
        return start
    }

    /** The file that was handed to Android to be shared. Before that it may still be half written. */
    private fun shared(extension: String): File {
        var file: File? = null
        assertTrue("no .$extension file: ${texts()}", await {
            val chooser = generateSequence { shadowOf(app).nextStartedActivity }.firstOrNull { it.action == Intent.ACTION_CHOOSER }
            val name = chooser?.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.getStringExtra(Intent.EXTRA_SUBJECT)
            file = name?.let { File(app.cacheDir, "shared/$it") }
            file != null
        })
        return file!!.also { assertEquals(extension, it.extension) }
    }

    /** What the page says that will be in the file. */
    private fun promised(format: String): String {
        tap("Exportar GPX, TCX ou FIT")
        tap("$format Compartilhar como $format")
        assertSees("No arquivo: ")
        return texts().first { it.startsWith("No arquivo: ") }
    }

    @Test
    fun `the file of an imported workout has the pulse its page draws`() {
        val start = imported()
        open()
        go(Route.Workout(start))
        assertSees("média 135 · máx. 150")
        val said = promised("TCX")
        tap("Compartilhar como TCX")
        val file = shared("tcx").readText()
        assertEquals("the pulse of each minute", (120..150).toList(), Regex("<HeartRateBpm><Value>(\\d+)<").findAll(file).map { it.groupValues[1].toInt() }.toList())
        assertTrue(said, "FC ao longo do treino" in said)
    }

    @Test
    fun `the file of a workout says no distance that its page leaves out`() {
        val start = imported("distance_m" to 350L)
        open()
        go(Route.Workout(start))
        assertSees("média 135 · máx. 150")
        assertFalse("${texts()}", sees("350") || sees("0,35"))
        val said = promised("TCX")
        tap("Compartilhar como TCX")
        assertEquals(listOf("0"), Regex("<DistanceMeters>([^<]*)<").findAll(shared("tcx").readText()).map { it.groupValues[1] }.toList())
        assertFalse(said, "distância" in said)
    }

    /** The report for the doctor, as it is read before it is shared. */
    private fun report(): String {
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("Revisar relatório")
        assertSees("Revise antes de compartilhar")
        return texts().single { it.startsWith("Relatório de saúde em PDF\n") }
    }

    @Test
    fun `the report for the doctor says no distance that the workout's page leaves out`() {
        imported("distance_m" to 350L)
        open()
        val report = report()
        assertTrue(report, "240" in report)
        assertFalse(report, "0,35" in report)
    }

    @Test
    fun `the report for the doctor has the pulse that the workout's page gives it`() {
        imported()
        open()
        val report = report()
        assertTrue(report, "média de 135 bpm · máxima de 150 bpm" in report)
    }

    /** That time of the last night as a spreadsheet writes it. */
    private fun clock(hour: String) = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochSecond(at(hour)).atZone(zone).toOffsetDateTime())

    private fun sheets(): Map<String, List<Map<String, String>>> {
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Exportar CSV")
        return ZipFile(shared("zip")).use { zip ->
            zip.entries().asSequence().associate { e ->
                val lines = zip.getInputStream(e).bufferedReader().readText().split("\r\n").dropLast(1).map { it.split(",") }
                e.name.removeSuffix(".csv") to lines.drop(1).map { lines.first().zip(it).toMap() }
            }
        }
    }

    @Test
    fun `the spreadsheets have today as the screens have it`() {
        night(0, "23:00" to "07:00")
        val recorded = store.sleeps(at("22:00"), at("08:00")).single()
        assertTrue(SleepAdjustmentsStore.save(store.context, recorded.start, recorded.end, at("23:30"), at("06:00")))
        // The band's own total is as old as its last summary. The minutes of the walk after it came later.
        val midnight = LocalDate.now().atStartOfDay(zone).toEpochSecond()
        put("summaries", "ts" to midnight, "tz" to offset.toLong(), "steps" to 4_000, "active_kcal" to 150, "resting_hr" to 57)
        store.putMinutes(offset, List(90) { MinuteSample(at("07:10") + it * 60L, steps = 100, distanceM = 70, activeKcal = 5, heartRate = 90) })
        store.notifyChanged()
        open()
        assertSees("9.000")
        assertSees("6h 30m")
        val all = sheets()
        val said = mapOf(
            "date" to LocalDate.now().toString(), "steps" to "9000", "active_kcal" to "450", "distance_m" to "6300", "resting_hr" to "57", "avg_hr" to "90",
            "sleep_start" to clock("23:30"), "sleep_end" to clock("06:00"), "asleep_min" to "390",
        )
        assertEquals(said, all["days_as_shown"].orEmpty().lastOrNull()?.filterKeys { it in said })
        // The night as the band recorded it stays, with what the user made of it beside it.
        val row = all.getValue("sleep").single()
        assertEquals(listOf(recorded.start, recorded.end, at("23:30"), at("06:00")).map { "$it" }, listOf("start", "end_ts", "corrected_start", "corrected_end").map { row[it] })
    }

    @Test
    fun `a night that was hidden is no night in the spreadsheets either`() {
        night(0, "23:00" to "07:00")
        val recorded = store.sleeps(at("22:00"), at("08:00")).single()
        SleepMarksStore.set(store.context, recorded.start, recorded.end, SleepMarks.Kind.HIDDEN)
        store.notifyChanged()
        open()
        val all = sheets()
        assertEquals("hidden", all.getValue("sleep").single()["corrected_kind"])
    }
}
