package club.touchtech.openmemeband.ui

import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Paint
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Layout
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.BundledApps
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.mediaApp
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.health.putAlerts
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.band.undoable
import club.touchtech.openmemeband.ui.components.OmbSnackbar
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.theme.code
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.trends.FitnessSnapshot
import club.touchtech.openmemeband.ui.trends.HrvSnapshot
import club.touchtech.openmemeband.ui.trends.LoadSnapshot
import club.touchtech.openmemeband.ui.trends.ReadinessSnapshot
import club.touchtech.openmemeband.ui.trends.RecoverySnapshot
import club.touchtech.openmemeband.ui.trends.TrainingPage
import club.touchtech.openmemeband.ui.trends.TrendDay
import club.touchtech.openmemeband.ui.trends.TrendRange
import club.touchtech.openmemeband.ui.trends.Trends
import club.touchtech.openmemeband.ui.trends.Vo2Snapshot
import club.touchtech.openmemeband.ui.trends.trainingSection
import club.touchtech.openmemeband.ui.workouts.Figures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.fakes.RoboCursor
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * No word torn in two, no text cut or laid over something else, and no number apart from its unit. As wide as a Galaxy S25+, which is
 * narrower than most, at the usual text size and at the largest that Android offers.
 */
class WholeTextsTest : RealUse() {
    private val zone get() = ZoneId.systemDefault()
    private val today get() = LocalDate.now()

    @After
    fun home() {
        carried.remove(BundledApps.TRAXK_ASSET)
        band.disconnect()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun at(hour: Int, minute: Int = 0, day: LocalDate = today) = day.atTime(hour, minute).atZone(zone).toEpochSecond()

    private fun put(table: String, vararg values: Pair<String, Number>) {
        val at = values.first().second.toLong()
        val row = ContentValues().apply {
            put("tz", zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds)
            values.forEach { (name, value) -> put(name, value.toLong()) }
        }
        app.features.health.store.writableDatabase.insertOrThrow(table, null, row)
    }

    /** 22:20 of a day with a night, a pulse and a workout, which can have [more], after three weeks of nights, which tell the usual bedtime. */
    private fun aDay(sport: Int = STRENGTH, vararg more: Pair<String, Number>) {
        atHour(22, 20)
        for (back in 0L..20L) {
            put("sleep", "start" to at(23, 28, today.minusDays(back + 1)), "end_ts" to at(6, 16, today.minusDays(back)), "light_min" to 402, "is_nap" to 0)
        }
        put("sleep", "start" to at(14, 30, today.minusDays(3)), "end_ts" to at(15, 10, today.minusDays(3)), "light_min" to 40, "is_nap" to 1)
        for (hour in 0..21) for (minute in 0..50 step 10) {
            put("minutes", "ts" to at(hour, minute), "hr" to 60 + hour + minute / 10, "steps" to if (hour > 6) 70 else 0, "stress" to 40, "energy" to 60)
        }
        put(
            "workouts", "start" to at(18, 10), "end_ts" to at(18, 50), "sport" to sport, "file_subtype" to 8, "duration_s" to 2_400,
            "kcal" to 361, "avg_hr" to 132, "max_hr" to 155, "vo2_max" to 46, *more,
        )
        put("summaries", "ts" to at(0), "steps" to 6_300, "active_kcal" to 252, "resting_hr" to 55, "recovery_hours" to 18, "updated_at" to at(22))
    }

    /** One of each kind the band notices by itself on [day], at the hours that take the most room, and [more] of the first. */
    private fun noticed(day: LocalDate = today, more: Int = 0) {
        fun kept(kind: BandAlertKind, from: Long, to: Long, limit: Int?, value: Int) = app.features.health.store.putAlerts(
            listOf(BandAlert(kind, from, to, limit, listOf(AlertReading(from, value)))), zone.rules.getOffset(Instant.ofEpochSecond(from)).totalSeconds, band = 1,
        )
        kept(BandAlertKind.HIGH_HEART_RATE, at(10, 10, day), at(12, 50, day), 100, 128)
        kept(BandAlertKind.LOW_HEART_RATE, at(10, 25, day), at(12, 55, day), 50, 44)
        kept(BandAlertKind.LOW_SPO2, at(10, 10, day), at(12, 50, day), 90, 84)
        kept(BandAlertKind.HIGH_STRESS, at(10, 10, day), at(12, 50, day), 80, 100)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(10, 10, day), at(12, 50, day), null, 0)
        repeat(more) { kept(BandAlertKind.HIGH_HEART_RATE, at(13 + it, 30, day), at(13 + it, 50, day), 100, 128) }
    }

    private fun show(language: String = "pt-rBR", fontScale: Float = 1f, twelve: Boolean = false, bold: Boolean = false, model: String = SimulatedBand.BAND_10) {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if (twelve) "12" else "24")
        open(language, height = 7000, fontScale = fontScale, width = 384, bold = bold)
        band.connect(model = model)
        settle(1200)
    }

    /** Ends this screen, for [show] to open the app once more. */
    private fun another() {
        band.disconnect()
        dropScreen()
    }

    private fun assertWhole(where: String) {
        assertEquals("cut on $where", emptyList<String>(), cutTexts())
        assertEquals("torn on $where", emptyList<String>(), brokenWords())
        assertEquals("covered on $where", emptyList<String>(), unreadTexts())
    }

    /** The lines of [text] end where its words do, with no hyphen. */
    private fun assertWords(text: String) = assertEquals(text, lines(text).joinToString(" "))

    @Test
    fun `the time left to recover keeps its words whole`() {
        aDay()
        show()
        go(Tab.TRENDS)
        assertEquals(listOf("Tempo de", "recuperação"), lines("Tempo de recuperação"))
        assertEquals(listOf("VO2 máximo"), lines("VO2 máximo"))
        another()
        show("en-rUS")
        go(Tab.TRENDS)
        assertEquals(listOf("Recovery time"), lines("Recovery time"))
    }

    /** Everything beside the ribbon at 22:20: the night, the workout, now, and the hour to sleep. */
    private fun ribbon(language: String, fontScale: Float, twelve: Boolean, vararg names: String) {
        show(language, fontScale, twelve)
        names.forEach(::assertSees)
        assertWhole("Hoje in $language at $fontScale")
    }

    @Test
    fun `the ribbon names every moment whole with the largest text`() {
        aDay()
        ribbon("pt-rBR", 2f, false, "Acordou 06:16 · 6h 42m", "Treino de força 18:10 · 40 min", "Hora de dormir 23:28")
    }

    @Test
    fun `the ribbon names every moment whole with the hours in AM and PM`() {
        aDay()
        ribbon("en-rUS", 1.5f, true, "Awake 6:16 AM · 6h 42m", "Strength training 6:10 PM · 40 min", "Usual bedtime 11:28 PM")
        another()
        ribbon("en-rUS", 2f, true, "Awake 6:16 AM · 6h 42m", "Strength training 6:10 PM · 40 min", "Usual bedtime 11:28 PM")
    }

    @Test
    fun `the ribbon gives a long name of a sport whole at the usual text size`() {
        aDay(sport = INDOOR_WALK)
        ribbon("pt-rBR", 1f, false, "Caminhada em ambiente fechado 18:10 · 40 min")
    }

    @Test
    fun `the resting pulse is told beside the day's line, never over it`() {
        aDay()
        show()
        go(Route.MetricDetail(Metric.HEART_RATE))
        val line = chart("Frequência cardíaca").boundsInRoot
        assertSees("Repouso 55")
        val told = nodes().filter { words(it) == "Repouso 55" }.map { it.boundsInRoot }
        assertEquals("over the line", emptyList<Any>(), told.filter { it.overlaps(line) })
        assertTrue("the dashed line has no name below the chart: $told", told.any { it.top >= line.bottom })
    }

    /** What is wrong with the texts of this page, then with what each of its charts says while a finger is on it: that lies over the chart, and may hide a part of it. */
    private fun wrong(): List<String> {
        val bad = badTexts()
        val unread = unreadTexts()
        val next = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == app.getString(R.string.chart_next_value) } }
        val held = next.flatMap {
            it.action()
            settle(240)
            badTexts() - bad.toSet()
        }
        return bad + unread + held.distinct().map { "with a chart held $it" }
    }

    /** What is wrong with the texts of this page while no finger is on it. */
    private fun still(): List<String> = badTexts() + unreadTexts()

    /** Every tab and every page with numbers of the band's: nothing cut, torn, or left without its unit. */
    private fun everyNumber(language: String, fontScale: Float, twelve: Boolean = false, bold: Boolean = false) {
        aDay()
        noticed()
        show(language, fontScale, twelve, bold)
        val found = mutableListOf<String>()
        fun note(where: Any) = wrong().forEach { found += "$where $it" }
        for (tab in Tab.entries) {
            go(tab)
            note(tab)
        }
        go(Tab.TRENDS)
        for (range in if (language == "en-rUS") listOf("Month", "Quarter") else listOf("Mês", "Trimestre")) {
            tap(range)
            settle(1500)
            note(range)
        }
        val details = Metric.entries.flatMap { listOf(Route.MetricDetail(it), Route.MetricDetail(it, period = Period.WEEK)) }
        for (route in listOf(Route.Sleep(), Route.Sleep(period = Period.MONTH), Route.Workout(at(18, 10)), Route.ActiveMinutes(), Route.Tasks, Route.RibbonField) + details) {
            go(route)
            note(route)
            back()
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `every number is whole at the usual text size`() = everyNumber("pt-rBR", 1f)

    /** Android's step above the usual size, the last one with cards side by side. */
    @Test
    fun `every number is whole with the text a little larger`() = everyNumber("pt-rBR", 1.15f)

    @Test
    fun `every number is whole with the text a little larger and the hours in AM and PM`() = everyNumber("en-rUS", 1.15f, twelve = true)

    @Test
    fun `every number is whole with bold text a little larger`() = everyNumber("en-rUS", 1.15f, twelve = true, bold = true)

    /** Not a step of Android's own, but other makers have it. */
    @Test
    fun `every number is whole between two steps of the text size`() = everyNumber("pt-rBR", 1.25f)

    @Test
    fun `every number is whole with the largest text`() = everyNumber("pt-rBR", 2f)

    @Test
    fun `every number is whole with the largest text and the hours in AM and PM`() = everyNumber("en-rUS", 2f, twelve = true)

    /** Under its curves they begin after the names of the stages, which leaves them the least room. */
    @Test
    fun `the hours when a night began and ended are read apart`() {
        atHour(22, 20)
        put("sleep", "start" to at(23, 28, today.minusDays(1)), "end_ts" to at(10, 16), "light_min" to 648, "is_nap" to 0)
        show("en-rUS", 2f, twelve = true)
        go(Route.Sleep())
        assertSees("10:16 AM")
        assertWhole("the night")
    }

    @Test
    fun `a long walk has its calories and its pace whole`() {
        aDay(WALK, "distance_m" to 12_400, "duration_s" to 9_114, "avg_pace_s" to 735, "kcal" to 1_234)
        show()
        go(Route.Workout(at(18, 10)))
        assertSees("1.234 kcal")
        assertSees("12:15 /km")
        assertWhole("the workout")
    }

    @Test
    fun `what another app measured is whole beside its name`() {
        val days = (1L..20L).map { at(7, 10, today.minusDays(it)) }
        app.features.health.store.putExternal(days.map { ExternalRow("p$it", "pressure", it, it, null, 121.0, 78.0, app = "com.omron.example") }, 1)
        for (fontScale in listOf(1f, 2f)) {
            if (fontScale == 2f) another()
            show(fontScale = fontScale)
            go(Route.SettingsSub(SettingsPage.OTHER_APPS))
            assertWords("Pressão arterial")
            assertSees("121/78 mmHg")
            assertWhole("the list of other apps' measures at $fontScale")
            go(Route.OtherAppMetric("pressure"))
            assertSees("Maior")
            assertWhole("the pressure at $fontScale")
        }
    }

    /** The phone has an app called [name]. */
    private fun install(packageName: String, name: String) {
        val own = ApplicationInfo().also {
            it.packageName = packageName
            it.nonLocalizedLabel = name
        }
        val main = ActivityInfo().also {
            it.packageName = packageName
            it.name = "$packageName.Main"
            it.applicationInfo = own
        }
        val phone = shadowOf(app.packageManager)
        phone.installPackage(PackageInfo().also { it.packageName = packageName; it.applicationInfo = own })
        phone.addOrUpdateActivity(main)
        phone.addIntentFilterForActivity(ComponentName(packageName, main.name), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    @Test
    fun `an app has its name whole where its notifications are chosen`() {
        install(CHAT, "WhatsApp Business")
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT), appRules = mapOf(CHAT to AppRule(titleOnly = true))) }
        for (fontScale in listOf(1.5f, 2f)) {
            if (fontScale == 2f) another()
            show(fontScale = fontScale)
            for (route in listOf(Route.AppPicker, Route.AppRulesList, Route.AppRules(CHAT))) {
                go(route)
                assertSees("WhatsApp Business")
                assertWhole("$route at $fontScale")
                back()
            }
        }
    }

    @Test
    fun `the apps chosen are counted whole beside their icons`() {
        app.features.update { it.copy(notificationsOn = true, allowedApps = (1..6).map { n -> "com.example.app$n" }.toSet()) }
        for (fontScale in listOf(1f, 2f)) {
            if (fontScale == 2f) another()
            show(fontScale = fontScale)
            go(Route.Alerts)
            assertSees("6 apps")
            assertWhole("Alertas at $fontScale")
        }
    }

    /** Sheets open over the page: the editors of the profile and of an alarm, and the one that asks for several permissions. */
    private fun sheets(fontScale: Float) {
        show(fontScale = fontScale)
        go(Route.SettingsSub(SettingsPage.PROFILE))
        tap("Editar perfil e metas")
        assertSees("Calorias diárias (kcal)")
        assertWhole("the profile's editor at $fontScale")
        assertWords("Data de nascimento")
        go(Tab.TODAY)
        go(Route.Alerts)
        tap("Mostrar chamadas recebidas")
        assertSees("Necessária")
        assertWhole("the permissions for calls at $fontScale")
        go(Tab.TODAY)
        go(Route.Alarms)
        tap("06:30 Todos os dias")
        assertSees("Salvar na pulseira")
        assertWhole("the alarm's editor at $fontScale")
        fun left(button: String) = nodes().first { words(it) == button }.boundsInRoot.left
        assertTrue("Excluir is not on the other side of Salvar at $fontScale", left("Excluir") < left("Salvar na pulseira"))
    }

    @Test
    fun `a sheet has its texts whole at the usual text size`() = sheets(1f)

    @Test
    fun `a sheet has its texts whole with the text a little larger`() = sheets(1.15f)

    @Test
    fun `a sheet has its texts whole with the largest text`() = sheets(2f)

    /** From when until when something works, in the three places that ask for it. A Band 10 won't take the last two; another band may. */
    @Test
    fun `two hours side by side are whole in AM and PM with the largest text`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        open("en-rUS", height = 7000, fontScale = 2f, width = 384)
        band.connect(0xF7EFFF3FL, "M0000B1", "Another band")
        go(Route.Alerts)
        tap("Quiet hours")
        assertSees("Until 7:00 AM")
        assertWhole("the quiet hours")
        go(Tab.TODAY)
        go(Route.DisplayLock)
        assertSees("Until 8:00 PM")
        tap("Scheduled")
        assertSees("Until 11:00 PM")
        assertWhole("the band's screen")
    }

    /** Each reason for being without the band has its own words and buttons, on the card of Controle and in the window that explains it. */
    private fun withoutTheBand(fontScale: Float) {
        band.batteryAge = 47 * 60_000L
        show(fontScale = fontScale)
        go(Tab.BAND)
        val found = mutableListOf<String>()
        for (error in LinkError.entries) {
            val explains = error.isFatal || error == LinkError.CANT_REACH
            band.disconnect(if (error.isFatal) LinkState.Failed(error) else LinkState.Waiting(error, System.currentTimeMillis() + 60_000))
            await { sees("Por quê?") == explains && !sees("Desconectar") }
            badTexts().forEach { found += "$error $it" }
            if (explains) {
                tap("Por quê?")
                tap("Outros motivos de falha")
                badTexts().forEach { found += "the reasons at $error $it" }
                tap("Fechar painel")
            }
        }
        assertEquals("", found.joinToString("\n"))
        assertSees("72% · há 47 min")
    }

    @Test
    fun `without the band its card and its reasons are whole at the usual text size`() = withoutTheBand(1f)

    @Test
    fun `without the band its card and its reasons are whole with the text a little larger`() = withoutTheBand(1.15f)

    @Test
    fun `without the band its card and its reasons are whole with the largest text`() = withoutTheBand(2f)

    @Test
    fun `the parts of the band have their names whole with the largest text in bold`() {
        show(fontScale = 2f, bold = true)
        go(Tab.BAND)
        assertSees("Sensores")
        assertWhole("Controle")
    }

    @Test
    fun `a button beside a text goes under it before a word is split`() {
        aDay()
        put("workouts", "start" to at(8, 10), "end_ts" to at(8, 50), "sport" to WALK, "file_subtype" to 8, "duration_s" to 2_400)
        show(fontScale = 2f)
        go(Tab.WORKOUTS)
        assertSees("Todos os tipos")
        assertWhole("Treinos")
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        assertSees("Reconectar automaticamente")
        assertWhole("Conexão")
    }

    /** Android draws the hyphen on its own: it isn't in the text, and only its layout knows of it. */
    private fun hyphenated(laid: TextLayoutResult, line: Int): Boolean {
        fun field(of: Any, name: String): Any = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)!!
        val paragraph = field((field(laid.multiParagraph, "paragraphInfoList") as List<*>).single()!!, "paragraph")
        val layout = field(field(paragraph, "layout"), "layout") as Layout
        return Layout::class.java.getMethod("getEndHyphenEdit", Int::class.java).invoke(layout, line) != Paint.END_HYPHEN_EDIT_NO_EDIT
    }

    /** Whether each line of [text] but the last ends in a hyphen, where it can't fit in one. */
    private fun hyphens(text: String, style: TextStyle): List<Boolean> {
        val laid = TextMeasurer(createFontFamilyResolver(app), Density(app), LayoutDirection.Ltr).measure(text, style, constraints = Constraints(maxWidth = 200))
        assertTrue("on one line", laid.lineCount > 1)
        return (0 until laid.lineCount - 1).map { hyphenated(laid, it) }
    }

    @Test
    fun `a word wider than its line goes on after a hyphen`() = assertTrue(hyphens("Acompanhamento", Omb.text.figureL).all { it })

    @Test
    fun `a key goes on in the next line with nothing added`() = assertTrue(hyphens("abcdefab".repeat(4), Omb.text.body.code()).none { it })

    @Test
    fun `the profile has each name whole with large text`() {
        for (fontScale in listOf(1.5f, 2f)) {
            if (fontScale == 2f) another()
            show(fontScale = fontScale)
            go(Route.SettingsSub(SettingsPage.PROFILE))
            assertWords("Data de nascimento")
            assertWords("Você")
        }
    }

    /** This page at the usual text size, a little larger and at the largest, with each text whole; [also] goes on from there to what is looked at next. */
    private fun wholeAtEverySize(page: Any, told: String, model: String = SimulatedBand.BAND_10, also: () -> Unit = {}) {
        for (fontScale in listOf(1f, 1.15f, 2f)) {
            if (fontScale > 1f) another()
            show(fontScale = fontScale, model = model)
            if (page is Tab) go(page) else go(page as Route)
            assertSees(told)
            assertWhole("$page at $fontScale")
            also()
            assertWhole("what comes after $page at $fontScale")
        }
    }

    /** Copies of a task that repeats on the longest list of days, and names as long as the band takes them. */
    @Test
    fun `a task has its title and its days whole, also where copies of it are removed`() {
        band.tasks.clear()
        repeat(2) { band.tasks += 1 + it to SimulatedBand.task("Tomar o remédio e medir a dor", days = 0b1101011) }
        repeat(2) { band.tasks += 3 + it to SimulatedBand.task("") }
        wholeAtEverySize(Route.Tasks, "Tomar o remédio e medir a dor") {
            tap("Remover")
            assertSees("Remover 2 tarefas")
        }
    }

    /** One that wakes in light sleep and goes by days off, of which this band has no list, and one that repeats as another app chose. */
    @Test
    fun `an alarm has its notes whole`() {
        fun alarm(repeat: Int, smart: Int) = Fields().message(2, SimulatedBand.time(7, 0)).int(3, repeat).bool(5, true).int(7, smart).encode()
        band.alarms += 3 to alarm(repeat = 2, smart = 1)
        band.alarms += 4 to alarm(repeat = 9, smart = 2)
        wholeAtEverySize(Route.Alarms, "Toca em feriado")
    }

    /** The band apps in this APK, by file. That of the tests may have none: they are built apart. */
    @Suppress("UNCHECKED_CAST")
    private val carried get() = BundledApps::class.java.getDeclaredField("loaded").apply { isAccessible = true }.get(BundledApps) as MutableMap<String, Any>

    /** The face in use has as long a name as its file can hold, and one of our own apps has a newer version in this APK. */
    @Test
    fun `what is installed on the band has its name whole, also on Controle`() {
        carried[BundledApps.TRAXK_ASSET] = Result.success(BundledApp(BundledApps.TRAXK_ASSET, AppFile(TraxkBandApp.APP, "Traxk", "1.10.0", 110)))
        band.apps += SimulatedBand.QuickApp(TraxkBandApp.APP, "Traxk")
        band.apps += SimulatedBand.QuickApp("com.example.calculator", "Calculadora científica", removable = false)
        band.faces.forEach { it.current = false }
        band.faces += SimulatedBand.Face("904", "Ponteiros com as estações do ano", current = false, removable = true)
        band.faces += SimulatedBand.Face("905", "Ponteiros com as estações do ano e as batidas do coração", current = true, removable = true)
        wholeAtEverySize(Route.FacesApps, "Atualização disponível: 1.10.0") {
            go(Tab.BAND)
            assertSees("as batidas do coração")
        }
    }

    /** Chooses a file called [name] in the phone's own list of files, which is open. */
    private fun choose(name: String, bytes: ByteArray) {
        val file = Uri.parse("content://files/1")
        val row = RoboCursor().apply {
            setColumnNames(listOf(OpenableColumns.DISPLAY_NAME))
            setResults(arrayOf(arrayOf<Any>(name)))
        }
        shadowOf(app.contentResolver).setCursor(file, row)
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { bytes.inputStream() }
        val asked = shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(file))
        settle(600)
    }

    /** The band is asked first whether it takes the face; meanwhile the card tells which file it is. */
    @Test
    fun `a face being installed has the name of its file whole`() {
        val face = ByteArray(0x80)
        byteArrayOf(0x5A, 0xA5.toByte()).copyInto(face)
        "365001234".toByteArray().copyInto(face, 0x28)
        val name = "mostrador_ponteiros_azuis_2026-12-24_final.bin"
        wholeAtEverySize(Route.FacesApps, "Mostrador (.bin)") {
            // The band never answers: the last one is still waiting for it.
            await { app.features.files.job.value !is FileJob.Working }
            tap("Mostrador (.bin)")
            choose(name, face)
            assertSees("Instalando $name")
        }
    }

    @Test
    fun `a city has its name and its zone whole, beside its clock and in the list to choose from`() {
        band.clocks.clear()
        band.clocks += listOf(INDIANAPOLIS, WASHINGTON)
        wholeAtEverySize(Route.WorldClocks, "Washington, D.C.") {
            tap("Adicionar cidade")
            type("Buscar", "argentina")
            assertSees("America/Argentina/Buenos_Aires")
        }
        another()
        show("en-rUS", 2f, twelve = true)
        go(Route.WorldClocks)
        assertSees("Washington, D.C.")
        assertWhole("the clocks in AM and PM")
    }

    /** Opened again, the page has the clocks before the cities; and the band may have a city that isn't in the app's list. */
    @Test
    fun `a clock is told by its code while its city isn't known`() {
        band.clocks += UNKNOWN_CITY
        show()
        repeat(2) {
            go(Route.WorldClocks)
            assertSees("Lisboa")
            assertSees(UNKNOWN_CITY)
            assertWhole("the clocks")
            back()
        }
    }

    @Test
    fun `the sport chosen has its name whole over the list of workouts`() {
        aDay(OUTDOOR_CLIMBING)
        put("workouts", "start" to at(8, 10), "end_ts" to at(8, 50), "sport" to WALK, "file_subtype" to 8, "duration_s" to 2_400)
        wholeAtEverySize(Tab.WORKOUTS, "Todos os tipos") {
            tap("Todos os tipos")
            tap("Escalada em rocha ao ar livre")
            await { !sees("Todos os tipos") }
        }
    }

    @Test
    fun `an app has a long name whole over its rules`() {
        install(CHAT, "Assistente de Configuração do Samsung Galaxy Watch Active")
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        wholeAtEverySize(Route.AppRules(CHAT), "Regras de Assistente de Configuração do Samsung Galaxy Watch Active")
    }

    /** The most that can be asked of a day, beside the rings of the older Hoje and in the window that changes it, where each goal can take the place of the last. */
    @Test
    fun `the highest goals are whole`() {
        aDay()
        app.features.health.store.writableDatabase.execSQL("UPDATE summaries SET steps = 28640, active_kcal = 2480")
        val goals = listOf(GoalKind.STEPS, GoalKind.CALORIES, GoalKind.WORKOUT).map { DailyGoal(it, it.max) }
        app.features.update { it.copy(todayClassic = true, dailyGoals = goals) }
        wholeAtEverySize(Tab.TODAY, "28.640") {
            tap("Editar metas")
            assertSees("50.000")
            assertTrue("${texts()}", "5.000" in texts())
            for (goal in listOf("Distância", "Sono", "Em pé")) {
                assertWhole("the window of the goals")
                tap(goal)
            }
            assertSees("Horas em que ficou em pé")
        }
    }

    /** What the app and the band ask of a day, when it isn't the same, is told in one page. */
    @Test
    fun `the calories asked of a day are written as its steps are`() {
        val goals = listOf(DailyGoal(GoalKind.STEPS, 50_000), DailyGoal(GoalKind.CALORIES, 5_000))
        app.features.update { it.copy(dailyGoals = goals, profile = UserProfile(178, 78f, LocalDate.of(1985, 5, 20), 1, goalSteps = 12_000, goalCalories = 1_200)) }
        show()
        go(Route.SettingsSub(SettingsPage.PROFILE))
        assertSees("50.000 passos · 5.000 kcal")
        assertSees("12.000 passos · 1.200 kcal")
        assertTrue("${texts()}", texts().containsAll(listOf("12.000", "1.200")))
    }

    /** In two languages, at the usual text size, a little larger, in bold too, and at the largest: what is wrong after each, as [look] tells it. */
    private fun atEverySize(look: () -> List<String>) {
        val found = mutableListOf<String>()
        for (language in listOf("pt-rBR", "en-rUS")) for ((fontScale, bold) in listOf(1f to false, 1.15f to false, 1.15f to true, 2f to false)) {
            if (language != "pt-rBR" || fontScale > 1f) another()
            show(language, fontScale, bold = bold)
            look().forEach { found += "$language $fontScale${if (bold) " bold" else ""} $it" }
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** Three are followed at a time, of the six there are. */
    @Test
    fun `every goal has its name whole beside its days`() {
        aDay()
        atEverySize {
            go(Tab.TRENDS)
            GoalKind.entries.chunked(3).flatMap { three ->
                app.features.update { it.copy(dailyGoals = three.map { kind -> DailyGoal(kind, kind.max) }) }
                settle(900)
                still().map { "$three $it" }
            }
        }
    }

    /** What the band and the app say of the training, each level with its own word beside the title of its card. */
    @Test
    fun `every level of the training is whole beside its title`() {
        val days = List(7) { TrendDay(today.minusDays(6L - it), 8_000, 400, 6_000, 55, 40, 97, 420, 90, 80) }
        val shares = List(7) { 40 + it }
        fun page(i: Int) = TrainingPage(
            loadDays = shares,
            load = LoadSnapshot(today, 640, 90, i % 4 + 1),
            fitness = FitnessSnapshot(today, 41, 65, -24, FitnessFatigue.Zone.entries[i], 90, shares.map { it.toFloat() }, shares.map { it + 9f }),
            hrv = HrvSnapshot(today, 45, 43, null, PersonalRange.Position.entries[i % 3], 9, shares),
            vo2 = Vo2Snapshot(46, at(8), Training.Vo2Rating.entries[i]),
            recovery = RecoverySnapshot(72, at(8)),
            readiness = Readiness.Level.entries[i % 3].let { level ->
                ReadinessSnapshot(ReadinessDay(today, Readiness.Score(72, level, emptyList(), Readiness.Factor.entries[i % 4]), 45.0, null, 20, 80, 55, null, null, null), 70, shares)
            },
        )
        atEverySize {
            FitnessFatigue.Zone.entries.indices.flatMap { i ->
                activity.setContent {
                    OpenMemeBandTheme(reduceMotion = true) {
                        LazyColumn(contentPadding = PaddingValues(16.dp)) { trainingSection(Trends(TrendRange.WEEK, today, days), page(i)) {} }
                    }
                }
                settle(600)
                assertTrue("the section is on screen", texts().any { "640" in it } && texts().any { "72" in it })
                still().map { "$i $it" }
            }
        }
    }

    /** Its time grows from four digits to eight, beside two other figures. */
    @Test
    fun `a workout going on for hours has its figures whole`() {
        atEverySize {
            // Begun from here: the band says of its own neither since when nor how long.
            app.features.health.phone.begin(WALK)
            assertTrue("the band never began it", await { band.exercise != null })
            go(Tab.WORKOUTS)
            listOf(1L to "1:0", 11L to "12:0").flatMap { (more, time) ->
                asleep(more)
                assertTrue("no time of $time: ${texts()}", await { texts().any { it.startsWith(time) } })
                still().map { "${time}0 $it" }
            }.also { band.finishWorkout() }
        }
    }

    /** A 1 is narrower than a 4, and the seconds go by: where each one is can't depend on that. */
    @Test
    fun `the figures of a workout stay in their places while they count`() {
        show()
        val places = listOf("11:11:11", "14:44:44", "20:08:48").associateWith { time ->
            activity.setContent {
                OpenMemeBandTheme(reduceMotion = true) {
                    Box(Modifier.width(312.dp)) { Figures(listOf("132" to "bpm", "1.234" to "kcal", time to "tempo"), Omb.text.figureL, Omb.colors.text, gap = 8.dp) }
                }
            }
            settle(300)
            find("tempo") { true }.boundsInRoot.topLeft
        }
        assertEquals("$places", 1, places.values.distinct().size)
        assertWhole("the figures")
    }

    /** One with a distance and one without, of the longest: on their pages and in the list of all. */
    @Test
    fun `a workout of half a day has its figures whole`() {
        aDay(STRENGTH, "duration_s" to 45_296, "kcal" to 8_888)
        put(
            "workouts", "start" to at(4, 20), "end_ts" to at(16, 55), "sport" to WALK, "file_subtype" to 8, "duration_s" to 45_296,
            "kcal" to 8_888, "avg_hr" to 132, "max_hr" to 155, "distance_m" to 108_800, "avg_pace_s" to 735,
        )
        atEverySize {
            go(Tab.WORKOUTS)
            still().map { "the list $it" } + listOf(at(18, 10), at(4, 20)).flatMap { start ->
                go(Route.Workout(start))
                assertSees("12:34:56")
                val time = lines("12:34:56")
                (still() + listOfNotNull("tells the time in $time".takeIf { time.size > 1 })).map { "$start $it" }.also { back() }
            }
        }
    }

    /** The widest words of the mark, where half of the day was measured. */
    @Test
    fun `how well a day was measured is told in whole words beside each title`() {
        aDay()
        app.features.health.store.writableDatabase.execSQL("DELETE FROM minutes WHERE ts >= ${at(12)}")
        atEverySize {
            val pages = listOf(Route.MetricDetail(Metric.HEART_RATE), Route.MetricDetail(Metric.STEPS), Route.ActiveMinutes())
            still().map { "Hoje $it" } + pages.flatMap { page ->
                go(page)
                still().map { "$page $it" }.also { back() }
            }
        }
    }

    @Test
    fun `a saved code has its name and its number whole`() {
        app.features.qrCodes.add("Cartão de embarque", "M1SOUZA/ANA E ABC123 GRUBSBJJ 1234 100Y001A0001 100", "AZTEC")
        app.features.qrCodes.add("Clube de compras", "7891234567895", "EAN_13")
        wholeAtEverySize(Route.QrCodes, "7891234567895") {
            tap("Cartão de embarque")
            assertSees("Mostrar na pulseira")
        }
    }

    /** With no room for another code the button turns grey, and it still lies over the list: two texts on top of each other can't be read. */
    @Test
    fun `the button over a full list hides what is under it`() {
        repeat(BandCodes.MAX_CODES) { app.features.qrCodes.add("Código $it", "Texto do código $it", "QR_CODE") }
        open(height = 800, width = 384)
        go(Route.QrCodes)
        fun row() = nodes().first { words(it).startsWith("Código 1 ") }.boundsInRoot.top
        fun button() = picture("Adicionar código").let { Bitmap.createBitmap(it, 40, 0, it.width - 80, it.height) }
        val (top, before) = row() to button()
        nodes().last { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }.config[SemanticsActions.ScrollBy].action?.invoke(0f, 40f)
        settle(900)
        assertEquals("the list moved under the button", top - 40, row(), 1f)
        assertTrue("the list shows through the button", before.sameAs(button()))
    }

    @Test
    fun `the city of the weather and the song playing are whole`() {
        val city = WeatherPlace("São José do Rio Preto", -20.82, -49.38)
        OpenMeteo().let {
            it.answers(app.features.weather)
            it[city] = 31
        }
        app.features.update { it.copy(weatherOn = true, weatherPlace = city, musicOn = true) }
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", ComponentName(app, BandNotificationListener::class.java).flattenToString())
        val player = mediaApp(app, "com.example.music")
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(player)
        shadowOf(player).setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Águas de Março").putString(MediaMetadata.METADATA_KEY_ARTIST, "Elis Regina e Tom Jobim").build(),
        )
        shadowOf(player).setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
        wholeAtEverySize(Route.WeatherMusic, "Águas de Março") {
            val state = lines("Elis Regina e Tom Jobim · tocando · vol. 0%")
            assertTrue("the volume stays beside its number: $state", state.none { it.endsWith("vol.") })
        }
    }

    @Test
    fun `why an alert can't ring is whole, with the button that makes it`() {
        band.heartRate.value = Fields().bool(1, false).int(2, 30).bool(3, true).int(4, 150).message(8, Fields().bool(1, true).int(2, 50)).encode()
        band.spo2.value = Fields().bool(1, true).int(2, 0).int(3, 0).message(4, Fields().bool(1, true).int(2, 90)).encode()
        wholeAtEverySize(Route.SettingsSub(SettingsPage.HEART_RATE), "Medir a cada 10 min") {
            go(Route.SettingsSub(SettingsPage.BLOOD_OXYGEN))
            assertSees("Só funciona com a medição ligada")
        }
    }

    /** Its line says something else when it is off. */
    @Test
    fun `the names of emojis are whole on and off, also when Controle finds them`() {
        wholeAtEverySize(Route.Alerts, "Os outros vão como [bolo]") {
            tap("Emojis pelo nome")
            assertSees("Os outros ficam de fora")
            assertWhole("without the names")
            tap("Emojis pelo nome")
            back()
            tap("Controle")
            type("Buscar qualquer ajuste", "emoji")
            assertSees("Emojis pelo nome")
        }
    }

    /** Controle finds it all the same, to say why it can't be changed there. */
    @Test
    fun `why a Band 10 has no such setting is whole where it is looked for`() {
        wholeAtEverySize(Tab.BAND, "Buscar qualquer ajuste") {
            for ((word, why) in listOf(
                "preferidos" to "não tem lista de contatos favoritos", "esportes" to "não deixa o celular mudar a lista de treinos", "print" to "não faz capturas da própria tela",
                "emergência" to "não respondeu sobre contatos de emergência", "modo noturno" to "não aceita o modo noturno pelo celular",
            )) {
                type("Buscar qualquer ajuste", word)
                assertSees(why)
                assertWhole("the reason told for $word")
                tap("Limpar")
            }
        }
    }

    /** Only another band lets the phone choose the workouts it lists. These are among the longest names of sports, and the longest words of one. */
    @Test
    fun `the apps and the workouts of another band are whole, with the choice between them`() {
        band.workoutList.value = Fields().apply {
            for ((code, shown) in listOf(707 to true, 118 to true, 303 to true, 1001 to false, 710 to false)) message(1, Fields().int(1, code).bool(2, shown))
        }.encode()
        wholeAtEverySize(Route.BandLayout, "Raramente usados", model = SimulatedBand.ANOTHER) {
            tap("Treinos")
            assertSees("Patinação no gelo em pista coberta")
            assertSees("Escalada em rocha ao ar livre")
        }
    }

    /** All that another band can tell of it: two people, and what the app only shows. */
    @Test
    fun `who another band calls in an emergency is whole, with the window that adds one`() {
        fun contact(name: String, number: String) = Fields().text(1, name).text(2, number)
        band.sos = Fields().bool(1, true).message(2, contact("Maria Aparecida do Nascimento", "+55 11 98888-7777")).message(4, contact("João", "11 97777-6666"))
            .int(5, 1).bool(6, true).int(7, 1).encode()
        wholeAtEverySize(Route.SosContacts, "Maria Aparecida do Nascimento", model = SimulatedBand.ANOTHER) {
            tap("Digitar um número")
            assertSees("Adicionar contato")
        }
    }

    /** With no answer from the band and a phone that may not notify it has the most to say, on its page and on Controle. */
    @Test
    fun `the check for an irregular rhythm is whole with all it has to say`() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        band.writes = Answers.SILENCE
        wholeAtEverySize(Route.SettingsSub(SettingsPage.HEART_RATE), "Verificar ritmo irregular") {
            val check = find("Verificar ritmo irregular") { it.config.contains(SemanticsProperties.ToggleableState) }
            if (check.config[SemanticsProperties.ToggleableState] == ToggleableState.Off) check.config[SemanticsActions.OnClick].action!!()
            assertSees("sem resposta. Vai de novo na próxima conexão")
            assertSees("Permita notificações para receber este aviso")
            explain("Ritmo irregular", label = "Como funciona")
            assertSees("Movimento e batidas fora de hora podem parecer ritmo irregular")
            assertWhole("the check, all open")
            back()
            tap("Controle")
            tap("O que ela mede")
            assertSees("sem resposta. Vai de novo na próxima conexão")
            assertWhole("the check on Controle")
            // One group at a time: both are taller than the window.
            tap("O que ela mede")
            tap("Você e suas metas")
            assertSees("A pulseira não confirma este envio")
        }
    }

    /** Six on one day, folded and opened, then the month they are in. */
    @Test
    fun `what the band noticed by itself is whole, with how it was reached`() {
        atHour(22, 20)
        noticed(more = 4)
        wholeAtEverySize(Route.MetricDetail(Metric.HEART_RATE), "6 vezes") {
            tap("Fora do limite")
            explain("Frequência baixa")
            explain("Ritmo irregular")
            assertSees("fora de um treino")
            assertSees("batidas fora de hora")
            assertWhole("the day, all open")
            go(Route.MetricDetail(Metric.HEART_RATE, period = Period.MONTH))
            assertSees("Frequência alta · 5 vezes")
        }
    }

    /** With every part in it: while it is chosen, and as it is read before it is shared. */
    @Test
    fun `the report for the doctor is whole with all that can go in it`() {
        aDay()
        noticed()
        wholeAtEverySize(Tab.TODAY, "Todas") {
            tap("Todas")
            tap("Relatório de saúde em PDF")
            listOf("Leituras diárias", "Ocorrências notadas pela pulseira", "Diário: como foi a noite e os fatores").forEach(::tap)
            assertSees("Saturação baixa")
            assertWhole("the choices of the report")
            tap("Revisar relatório")
            assertSees("Frequência alta · 10:10 – 12:50 · limite de 100 bpm · até 128 bpm")
            assertWhole("the report")
        }
    }

    @Test
    fun `the hour of a question on the wrist is whole`() {
        WristQuestionStore.save(app, WristQuestions.Question("q1", "Tomou café depois das 14:00?", 22 * 60))
        wholeAtEverySize(Route.WristQuestions, "Todo dia às 22:00") { assertEquals(listOf("Todo dia às 22:00"), lines("Todo dia às 22:00")) }
        another()
        show("en-rUS", 2f, twelve = true)
        go(Route.WristQuestions)
        assertSees("Every day at 10:00 PM")
        assertWhole("the questions in AM and PM")
    }

    /** Each kind of message that comes with a button, and the longest of the others: at the bottom for a few seconds, over whatever is on screen. */
    @Test
    fun `a message at the bottom is whole beside its button`() {
        fun of(list: Int, text: Int, vararg args: Any) = BandMessage(text, args.asList(), action = R.string.band_retry, about = list)
        val messages = listOf(
            of(R.string.vib_title, R.string.band_change_refused), of(R.string.vib_title, R.string.band_save_no_answer),
            of(R.string.band_tasks_title, R.string.band_dupes_failed), of(R.string.band_tasks_title, R.string.band_dupes_partial, 12, 30),
            undoable(R.string.day_alarm_moved) {}, undoable(R.string.ready_applied) {}, BandMessage(R.string.restore_not_a_backup),
        )
        // What is told away from its page: the name of the setting, then how the change ended.
        fun about(name: Int, end: Int) = BandMessage(R.string.control_value, listOf(activity.getString(name), activity.getString(end)))
        atEverySize {
            val ends = listOf(
                about(R.string.traxk_sensor_title, R.string.traxk_sensor_failed), about(R.string.traxk_sensor_title, R.string.traxk_sensor_refused),
                about(R.string.mode_title, R.string.mode_not_confirmed),
            )
            (messages + ends).flatMap { message ->
                val shown = AppMessages().apply { show(message, activity.resources) }.host.currentSnackbarData!!
                activity.setContent { OpenMemeBandTheme(reduceMotion = true) { Box(Modifier.padding(16.dp)) { OmbSnackbar(shown) } } }
                settle(300)
                assertSees(shown.visuals.message)
                still().map { "${shown.visuals.message}: $it" }
            }
        }
    }

    private companion object {
        const val WALK = 2
        const val OUTDOOR_CLIMBING = 1001
        const val STRENGTH = 308
        const val INDOOR_WALK = 333
        const val CHAT = "com.whatsapp.w4b"
        const val INDIANAPOLIS = "C56"
        const val WASHINGTON = "C230"
        const val UNKNOWN_CITY = "C9999"
    }
}
