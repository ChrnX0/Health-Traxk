package club.touchtech.openmemeband.ui

import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Paint
import android.provider.Settings
import android.text.Layout
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.code
import club.touchtech.openmemeband.ui.today.Period
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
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

    private fun show(language: String = "pt-rBR", fontScale: Float = 1f, twelve: Boolean = false) {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if (twelve) "12" else "24")
        open(language, height = 7000, fontScale = fontScale, width = 384)
        band.connect()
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

    /** What is wrong with the texts of this page, then with what each of its charts says while a finger is on it. */
    private fun wrong(): List<String> {
        val still = badTexts()
        val next = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == app.getString(R.string.chart_next_value) } }
        val held = next.flatMap {
            it.action()
            settle(240)
            badTexts() - still.toSet()
        }
        return still + held.distinct().map { "with a chart held $it" }
    }

    /** Every tab and every page with numbers of the band's: nothing cut, torn, or left without its unit. */
    private fun everyNumber(language: String, fontScale: Float, twelve: Boolean = false) {
        aDay()
        show(language, fontScale, twelve)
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

    /** Not a step of Android's own, but other makers have it. */
    @Test
    fun `every number is whole between two steps of the text size`() = everyNumber("pt-rBR", 1.25f)

    @Test
    fun `every number is whole with the largest text`() = everyNumber("pt-rBR", 2f)

    @Test
    fun `every number is whole with the largest text and the hours in AM and PM`() = everyNumber("en-rUS", 2f, twelve = true)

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
    @Test
    fun `without the band its card and its reasons are whole with the largest text`() {
        band.batteryAge = 47 * 60_000L
        show(fontScale = 2f)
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

    private companion object {
        const val WALK = 2
        const val STRENGTH = 308
        const val INDOOR_WALK = 333
        const val CHAT = "com.whatsapp.w4b"
    }
}
