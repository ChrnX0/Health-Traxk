package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.font.FontWeight
import club.touchtech.openmemeband.data.ShadowPdf
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepMarksStore
import club.touchtech.openmemeband.health.importBatch
import club.touchtech.openmemeband.health.putAlerts
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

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
            file = name?.let { File(app.cacheDir, "shared").walk().single { f -> f.name == it } }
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
        assertTrue(said, "batimentos ao longo do treino" in said && "batimento médio e máximo" in said)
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

    /** The report for the doctor as it is read before it is shared, after a tap on each of the [choices]. */
    private fun report(vararg choices: String): String {
        tap("Todas")
        tap("Relatório de saúde em PDF")
        choices.forEach(::tap)
        tap("Revisar relatório")
        return reviewedReport()
    }

    /** Another app may take its time to read what it was given. */
    @Test
    fun `whoever still reads a file goes on with it when the next one is made`() {
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Exportar em CSV")
        val first = shared("zip")
        val before = first.readBytes()
        first.inputStream().use { reading ->
            val begun = reading.readNBytes(100)
            night(0, "23:00" to "07:00")
            tap("Exportar em CSV")
            assertFalse("the night isn't in the next one", before.contentEquals(shared("zip").readBytes()))
            assertArrayEquals(before, begun + reading.readBytes())
        }
    }

    /** "distância" and "calorias" are words of the sentence that says what is in a file. By itself on a button each is a name. */
    @Test
    fun `what the report can tell is offered by its name`() {
        open()
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("Leituras diárias")
        tap("Ocorrências notadas pela pulseira")
        val offered = nodes().filter { SemanticsProperties.ToggleableState in it.config }.map(::words)
        assertTrue("$offered", offered.size > 12 && offered.any { it.equals("distância", ignoreCase = true) })
        assertEquals(emptyList<String>(), offered.filter { it.first().isLowerCase() })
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

    /** The words of one's own can be a remedy. The note is what the person wrote to themselves. */
    @Test
    fun `the report for the doctor has what was said of each morning`() {
        fun say(back: Long, entry: SleepDiaryStore.Entry) = SleepDiaryStore.save(app, LocalDate.now().toEpochDay() - back, entry)
        say(0, SleepDiaryStore.Entry(energy = 2))
        say(1, SleepDiaryStore.Entry(quality = 4, energy = 5, factors = setOf("alcohol", "caffeine", "own:chá", "own:banho"), note = "só para mim"))
        say(2, SleepDiaryStore.Entry(factors = setOf("own:dipirona")))
        open()
        val report = report("Diário: como foi a noite e os fatores")
        for (told in listOf("energia 2/5", "qualidade 4/5 · energia 5/5 · Cafeína tarde · Álcool · banho · chá", "dipirona")) assertTrue("$told: $report", told in report)
        for (kept in listOf("sem nota", "só para mim")) assertFalse("$kept: $report", kept in report)
    }

    /** An irregular rhythm on the first day of the report's week and a high pulse on two others, today being one. The low oxygen was before it. */
    private fun noticed() {
        fun alert(kind: BandAlertKind, from: String, to: String, back: Long, limit: Int?, vararg values: Int) =
            BandAlert(kind, at(from, back), at(to, back), limit, values.mapIndexed { i, v -> AlertReading(at(from, back) + i * 60, v) })
        store.putAlerts(
            listOf(
                alert(BandAlertKind.LOW_SPO2, "07:30", "07:45", 7, 90, 88),
                alert(BandAlertKind.IRREGULAR_RHYTHM, "05:30", "05:45", 6, null),
                alert(BandAlertKind.HIGH_HEART_RATE, "06:02", "06:12", 2, 100, 104),
                alert(BandAlertKind.HIGH_HEART_RATE, "07:15", "07:25", 2, 100, 128),
                alert(BandAlertKind.HIGH_HEART_RATE, "07:00", "07:10", 0, 100, 109),
            ),
            offset, band = 1,
        )
        store.notifyChanged()
    }

    private fun day(back: Long) = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.forLanguageTag("pt-BR")).format(LocalDate.now().minusDays(back))

    /** The lines under that title, up to the next part. */
    private fun part(report: String, title: String) = report.substringAfter("\n$title\n", "no $title in $report").substringBefore("\n\n").lines()

    @Test
    fun `the report for the doctor has what the band noticed, as its pages tell it`() {
        noticed()
        open()
        assertEquals(
            listOf(
                "Frequência alta: 3 vezes em 2 dias · até 128 bpm",
                "Ritmo irregular: 1 vez em 1 dia",
                "${day(6)}: Ritmo irregular · 05:30 – 05:45",
                "${day(2)}: Frequência alta · 06:02 – 06:12 · limite de 100 bpm · até 104 bpm",
                "${day(2)}: Frequência alta · 07:15 – 07:25 · limite de 100 bpm · até 128 bpm",
                "${day(0)}: Frequência alta · 07:00 – 07:10 · limite de 100 bpm · até 109 bpm",
                "A pulseira só guarda isto com o alerta de cada medida ligado. A falta de registro não quer dizer que nada aconteceu.",
                "Ritmo irregular: A pulseira verifica sozinha, só no pulso e depois de uns 2 minutos sem movimento. Ela guarda só quando começou e quando terminou. " +
                    "Movimento e batidas fora de hora também podem aparecer aqui.",
            ),
            part(report("Ocorrências notadas pela pulseira"), "Ocorrências notadas pela pulseira"),
        )
    }

    /** Each night's line said "origem: sincronização da pulseira", thirty times over in a month. */
    @Test
    fun `the report says once where its nights come from`() {
        night(0, "23:00" to "07:00")
        night(1, "23:00" to "06:00")
        open()
        val sleep = part(report(), "Sono")
        assertEquals("$sleep", listOf("${day(1)}: 7h 00m", "${day(0)}: 8h 00m"), sleep.filter { "h 00m" in it && "Média" !in it })
        assertEquals("$sleep", listOf("Origem: registro da pulseira."), sleep.filter { "rigem" in it })
    }

    @Test
    fun `the report marks the nights that came from Mi Fitness among those of the band`() {
        night(0, "23:00" to "07:00")
        importedNight(1)
        open()
        val sleep = part(report(), "Sono")
        assertTrue("$sleep", "${day(1)}: 7h 40m · do Mi Fitness" in sleep && "${day(0)}: 8h 00m" in sleep)
        assertEquals("$sleep", listOf("Origem: registro da pulseira, menos nas noites marcadas “do Mi Fitness”."), sleep.filter { "rigem" in it })
    }

    @Test
    fun `the report of nights that all came from Mi Fitness marks none of them`() {
        importedNight(1)
        open()
        val sleep = part(report(), "Sono")
        assertTrue("$sleep", "${day(1)}: 7h 40m" in sleep)
        assertEquals("$sleep", listOf("Origem: importação do Mi Fitness."), sleep.filter { "rigem" in it })
    }

    @Test
    fun `the report of no night says nothing of where they come from`() {
        open()
        val sleep = part(report(), "Sono")
        assertEquals("$sleep", emptyList<String>(), sleep.filter { "rigem" in it })
    }

    private fun importedNight(back: Long) = store.importBatch {
        it.sleep(
            HealthStore.Sleep(at("23:00", back), at("07:00", back), offset, 60, 300, 100, 20, 77, 55, 96, nap = false, source = MiFitnessExport.SLEEP_SOURCE),
            emptyList(),
        )
    }

    /** How many pages were shared, each with something written on it. */
    private fun pages(): Int {
        val all = BitmapFactory.decodeFile(shared("pdf").path)
        assertEquals("the width of an A4", 595, all.width)
        val dots = IntArray(all.width * all.height).also { all.getPixels(it, 0, all.width, 0, 0, all.width, all.height) }
        val pages = dots.toList().chunked(595 * 842)
        pages.forEachIndexed { i, page -> assertTrue("nothing on page ${i + 1} of ${pages.size}", page.count { Color.luminance(it) < 0.4f } > 100) }
        return pages.size
    }

    @Test
    @Config(shadows = [ShadowPdf::class])
    fun `the report for the doctor is shared as a PDF of as many pages as it needs`() {
        open()
        report("Leituras diárias")
        tap("Compartilhar PDF")
        assertEquals("a week", 1, pages())
        tap("Editar")
        tap("30 dias")
        tap("Revisar relatório")
        reviewedReport()
        tap("Compartilhar PDF")
        assertTrue("a month", pages() > 1)
        assertGone("Não foi possível criar ou compartilhar o PDF")
    }

    /** A file stands where the folder of the reports has to go. */
    @Test
    @Config(shadows = [ShadowPdf::class])
    fun `a PDF that failed is said to have failed until it's tried again`() {
        val folder = File(app.cacheDir, "shared/health-reports").apply { parentFile!!.mkdirs(); writeText("") }
        open()
        report()
        tap("Compartilhar PDF")
        assertSees("Não foi possível criar ou compartilhar o PDF")
        folder.delete()
        tap("Compartilhar PDF")
        assertEquals(1, pages())
        assertGone("Não foi possível criar ou compartilhar o PDF")
    }

    @Test
    @Config(shadows = [ShadowPdf::class])
    fun `the nights of a week are shared as a PDF`() {
        night(0, "23:00" to "07:00")
        open()
        go(Route.Sleep())
        tap("Semana")
        tap("Compartilhar PDF do sono")
        assertEquals(1, pages())
    }

    /** All in one text, a screen reader went through a month of days with no way to stop at one. */
    @Test
    fun `the report is read line by line, and by its titles`() {
        noticed()
        open()
        report("Ocorrências notadas pela pulseira")
        assertEquals(
            listOf("Relatório de saúde em PDF", "Health-Traxk | Relatório de saúde", "Sono", "Treinos", "Ocorrências notadas pela pulseira"),
            inFront().filter { it.config.contains(SemanticsProperties.Heading) }.map(::words).filter { it != "Revise antes de compartilhar" },
        )
        val line = nodes().firstOrNull { words(it) == "${day(6)}: Ritmo irregular · 05:30 – 05:45" }
        assertTrue("${texts()}", line != null)
        val said = line!!.config[SemanticsProperties.Text].single()
        assertEquals("the day leads its line", listOf(day(6) to FontWeight.Bold), said.spanStyles.map { said.text.substring(it.start, it.end).replace('\u00a0', ' ') to it.item.fontWeight })
    }

    @Test
    fun `the report can be only of what the band noticed, and of the kinds chosen`() {
        noticed()
        open()
        val part = part(report("Sono", "Treinos", "Ocorrências notadas pela pulseira", "Ritmo irregular"), "Ocorrências notadas pela pulseira")
        assertEquals("Frequência alta: 3 vezes em 2 dias · até 128 bpm", part.first())
        assertFalse("$part", part.any { "Ritmo" in it || "batidas" in it })
    }

    @Test
    fun `with nothing noticed the report says what that doesn't mean`() {
        open()
        assertEquals(
            listOf(
                "Nenhuma ocorrência guardada neste período.",
                "A pulseira só guarda isto com o alerta de cada medida ligado. A falta de registro não quer dizer que nada aconteceu.",
            ),
            part(report("Ocorrências notadas pela pulseira"), "Ocorrências notadas pela pulseira"),
        )
    }

    /** With no reading chosen each day was told as one with nothing recorded, which a doctor would believe. */
    @Test
    fun `a part with nothing chosen in it stays out of the report`() {
        noticed()
        store.putMinutes(offset, listOf(MinuteSample(at("08:00", 1), steps = 8_000)))
        open()
        val report = report(
            "Leituras diárias", "Frequência em repouso", "Oxigênio no sangue", "Estresse", "Passos",
            "Ocorrências notadas pela pulseira", "Frequência alta", "Frequência baixa", "Oxigênio baixo", "Estresse alto", "Ritmo irregular",
        )
        assertFalse(report, "Leituras diárias" in report || "Nada registrado" in report)
        assertFalse(report, "Ocorrências" in report || "ocorrência" in report)
        tap("Editar")
        tap("Sono")
        tap("Treinos")
        assertTrue("a report of nothing: ${texts()}", find("Revisar relatório") { it.config.contains(SemanticsActions.OnClick) }.config.contains(SemanticsProperties.Disabled))
    }

    /** That time of the last night as a spreadsheet writes it. */
    private fun clock(hour: String) = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochSecond(at(hour)).atZone(zone).toOffsetDateTime())

    private fun sheets(): Map<String, List<Map<String, String>>> {
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Exportar em CSV")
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

    /** With no room for the files that leave the app, as on a full phone. */
    private fun noRoom() = File(app.cacheDir, "shared").writeText("")

    @Test
    fun `the app's own report that couldn't be written is said to have failed`() {
        noRoom()
        open()
        go(Route.SettingsSub(SettingsPage.DIAGNOSTICS))
        tap("Compartilhar relatório")
        assertSees("Não foi possível exportar o arquivo.")
    }

    @Test
    fun `the band's own files that couldn't be written are said to have failed`() {
        noRoom()
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Compartilhar arquivos")
        assertSees("Não foi possível exportar o arquivo.")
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
