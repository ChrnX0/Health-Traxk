package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.NotificationManager
import android.graphics.Paint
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
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.health.AwaitedWorkout
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.SleepDiaryReminder
import club.touchtech.openmemeband.protocol.features.UserProfile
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
import club.touchtech.openmemeband.ui.today.TodaySyncCard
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
import club.touchtech.openmemeband.ui.workouts.AwaitedCard
import club.touchtech.openmemeband.ui.workouts.Figures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import kotlin.math.ln
import kotlin.math.roundToInt

/** What the app itself says in its longest words: goals, levels, figures, windows, messages and states of the band. */
class WholeTextsTest : WholeTexts() {
    /** Sheets open over the page: the editors of the profile and of an alarm, the one that asks for several permissions, and the chooser of cards. */
    private fun sheets(fontScale: Float, width: Int = 384) {
        show(fontScale = fontScale, width = width)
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
        fun middle(button: String) = nodes().first { words(it) == button }.boundsInRoot.center.x
        assertTrue("Excluir is not on the other side of Salvar at $fontScale", middle("Excluir") < middle("Salvar na pulseira"))
        go(Tab.TODAY)
        // The first one is that of the goals.
        nodes().last { words(it) == "Editar" }.config[SemanticsActions.OnClick].action?.invoke()
        assertSees("Só quando há dados")
        assertWhole("the chooser of cards at $fontScale")
        // Beside what moves and hides the card it had a line for each of its words.
        val note = lines("Só quando há dados")
        assertTrue("the note of a card at $fontScale: $note", note.size <= 3)
    }

    @Test
    fun `a sheet has its texts whole at the usual text size`() = sheets(1f)

    @Test
    fun `a sheet has its texts whole with the text a little larger`() = sheets(1.15f)

    @Test
    fun `a sheet has its texts whole with the largest text`() = sheets(2f)

    @Test
    fun `a sheet has its texts whole with the screen zoom at its largest`() = sheets(1f, width = 320)

    @Test
    fun `a sheet has its texts whole with the screen zoom and the text at their largest`() = sheets(2f, width = 320)

    /** From when until when something works, in the three places that ask for it. A Band 10 won't take the last two; another band may. */
    @Test
    fun `two hours side by side are whole in AM and PM with the largest text`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        for (width in listOf(384, 320)) {
            if (width == 320) another()
            open("en-rUS", height = 7000, fontScale = 2f, width = width)
            band.connect(0xF7EFFF3FL, "M0000B1", "Another band")
            go(Route.Alerts)
            if (width == 384) tap("Quiet hours")
            assertSees("Until 7:00 AM")
            assertWhole("the quiet hours at $width dp")
            go(Tab.TODAY)
            go(Route.DisplayLock)
            assertSees("Until 8:00 PM")
            tap("Scheduled")
            assertSees("Until 11:00 PM")
            assertWhole("the band's screen at $width dp")
        }
    }

    /** Each reason for being without the band has its own words and buttons, on the card of Controle and in the window that explains it. */
    private fun withoutTheBand(fontScale: Float, width: Int = 384) {
        band.batteryAge = 47 * 60_000L
        show(fontScale = fontScale, width = width)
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
    fun `without the band its card and its reasons are whole with the screen zoom and the text at their largest`() = withoutTheBand(2f, width = 320)

    /** What anybody sees first: the bands of this phone, the key, and the check of the connection with all that can go wrong in it. */
    private fun firstUse(language: String, size: Size): List<String> {
        val found = mutableListOf<String>()
        fun note(step: String) = still().forEach { found += "$language $size $step $it" }
        open(language, height = 7000, fontScale = size.fontScale, setup = true, width = size.width, bold = size.bold)
        note("the bands")
        band.connect()
        settle(1500)
        note("the key")
        for (typed in listOf("00112233", "chave", KEY.chunked(2).joinToString(":"), KEY)) {
            type(app.getString(R.string.key_card_title), typed)
            note("the key '$typed'")
        }
        tap(app.getString(R.string.settings_setup_help_title))
        assertSees(app.getString(R.string.settings_setup_help_sheet_title))
        note("where the key is")
        tap(app.getString(R.string.settings_setup_help_got_it))
        tap(app.getString(R.string.settings_setup_save))
        for (link in listOf(LinkState.Idle, LinkState.Connecting) + LinkError.entries.map { LinkState.Failed(it) }) {
            band.disconnect(link)
            settle(300)
            assertSees(app.getString(R.string.settings_setup_finish_title))
            note("$link")
        }
        band.connect()
        settle(1200)
        note("connected")
        another()
        return found
    }

    @Test
    fun `the first use of the app is whole at each step`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        assertEquals("", listOf("pt-rBR", "en-rUS").flatMap { language -> sizes.filter { it.width == 320 }.flatMap { firstUse(language, it) } }.joinToString("\n"))
    }

    /** The words are wider, and the names of the cards end with an arrow. */
    @Test
    fun `the four tabs are whole in Android's bold letters`() {
        aDay()
        atEach(listOf(Size(1f, bold = true), Size(1.15f, bold = true))) { size ->
            for (tab in Tab.entries) {
                go(tab)
                assertWhole("$tab at $size")
            }
        }
    }

    @Test
    fun `the parts of the band have their names whole with the largest text in bold`() {
        atEach(listOf(Size(2f, bold = true), Size(2f, width = 320, bold = true))) { size ->
            go(Tab.BAND)
            assertSees("Sensores")
            assertWhole("Controle at $size")
        }
    }

    @Test
    fun `a button beside a text goes under it before a word is split`() {
        aDay()
        put("workouts", "start" to at(8, 10), "end_ts" to at(8, 50), "sport" to WALK, "file_subtype" to 8, "duration_s" to 2_400)
        atEach(listOf(Size(2f), Size(2f, width = 320))) { size ->
            go(Tab.WORKOUTS)
            assertSees("Todos os tipos")
            assertWhole("Treinos at $size")
            go(Route.SettingsSub(SettingsPage.CONNECTION))
            assertSees("Reconectar automaticamente")
            assertWhole("Conexão at $size")
        }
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

    /** The most that can be asked of a day, beside the rings of the older Hoje and in the window that changes it, where each goal can take the place of the last. */
    @Test
    fun `the highest goals are whole`() {
        aDay()
        app.features.health.store.writableDatabase.execSQL("UPDATE summaries SET steps = 28640, active_kcal = 2480")
        val goals = listOf(GoalKind.STEPS, GoalKind.CALORIES, GoalKind.WORKOUT).map { DailyGoal(it, it.max) }
        app.features.update { it.copy(todayClassic = true, dailyGoals = goals) }
        wholeAtEverySize(Tab.TODAY, "28.640") {
            tap("Editar metas")
            assertSees("Passos, 50.000")
            assertSees("Calorias, 5.000")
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
        assertTrue("${texts()}", written().containsAll(listOf("12.000", "1.200")))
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
        val averages = listOf(20.0, 42.0, 100.0).map { usual -> PersonalRange.of(NightMetric.HRV, List(9) { Reading(it.toLong(), usual + it % 3, "band") }) }
        fun page(i: Int) = TrainingPage(
            loadDays = shares,
            load = LoadSnapshot(today, 640, 90, i % 4 + 1),
            fitness = FitnessSnapshot(today, 41, 65, -24, FitnessFatigue.Zone.entries[i], 90, shares.map { it.toFloat() }, shares.map { it + 9f }),
            hrv = HrvSnapshot(today, 45, 43, averages[i % 3], averages[2 - i % 3], PersonalRange.Position.entries[i % 3], 9, shares),
            vo2 = Vo2Snapshot(46, at(8), Training.Vo2Rating.entries[i]),
            recovery = RecoverySnapshot(72, at(8)),
            readiness = Readiness.Level.entries[i % 3].let { level ->
                ReadinessSnapshot(ReadinessDay(today, Readiness.Score(72, level, emptyList(), Readiness.Factor.entries[i % 4]), 45.0, null, 20, 410, null, 55, null, null, null), 70, shares)
            },
        )
        atEverySize {
            FitnessFatigue.Zone.entries.indices.flatMap { i ->
                activity.setContent {
                    OpenMemeBandTheme(reduceMotion = true) {
                        LazyColumn(contentPadding = PaddingValues(16.dp)) { trainingSection(Trends(TrendRange.WEEK, today, days), page(i), onVo2 = {}) {} }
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

    /** Its sets have a button beside those that pause and end it. */
    @Test
    fun `a strength workout has its buttons whole, going on and in a pause`() {
        atEverySize {
            app.features.health.phone.begin(STRENGTH)
            assertTrue("the band never began it", await { band.exercise != null })
            go(Tab.WORKOUTS)
            listOf(R.string.live_workout_pause, R.string.live_workout_resume).flatMap { button ->
                assertSees(told(button))
                still().map { "$button $it" }.also { if (button == R.string.live_workout_pause) tap(told(button)) }
            }.also { band.finishWorkout() }
        }
    }

    /** The page of a walk is open on the wrist, and asks for the phone's location. */
    @Test
    fun `what is told of the location before a workout begins on the wrist is whole`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        atEverySize {
            band.openWorkoutPage(WALK)
            go(Tab.WORKOUTS)
            listOf(R.string.workouts_live_waiting, R.string.workouts_live_ready).flatMap { said ->
                if (said == R.string.workouts_live_ready) fix()
                assertTrue("not told: ${texts()}", await { app.getString(said) in written() })
                still().map { "${app.getString(said)}: $it" }
            }.also {
                band.leaveWorkoutPage()
                // Turned off and on again, the phone's GPS has to look anew.
                app.features.health.gps.setEnabled(false)
                app.features.health.gps.setEnabled(true)
            }
        }
    }

    /** The sport with the longest name, and one that the band may not have kept. Both ended yesterday, so that the date is told too. */
    @Test
    fun `what is told of a workout until its record comes is whole`() {
        val yesterday = System.currentTimeMillis() / 1000 - 86_400
        val skated = AwaitedWorkout.State(PhoneGps.Ended(sport = 707, since = yesterday - 3_600, fromStart = true, at = yesterday))
        val ran = AwaitedWorkout.State(skated.workout.copy(sport = 1), leastMetres = 100)
        val lost = AwaitedWorkout.State(skated.workout.copy(at = null, lostAt = yesterday))
        val states = listOf(skated, ran, lost).flatMap { listOf(it to true, it to false, it.copy(late = true) to true) }
        atEverySize {
            states.flatMap { (state, connected) ->
                activity.setContent {
                    OpenMemeBandTheme(reduceMotion = true) { Box(Modifier.padding(16.dp)) { AwaitedCard(state, connected, {}, {}) } }
                }
                settle(300)
                assertTrue("not told: ${written()}", written().size >= 2)
                still().map { "$state, ${if (connected) "in reach" else "out of reach"}: $it" }
            }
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
        lit(days = 2)
        app.features.health.store.writableDatabase.execSQL("DELETE FROM minutes WHERE ts >= ${at(12)}")
        atEverySize {
            val pages = listOf(Route.MetricDetail(Metric.HEART_RATE), Route.MetricDetail(Metric.STEPS), Route.ActiveMinutes(), Route.LightMovement())
            still().map { "Hoje $it" } + pages.flatMap { page ->
                go(page)
                still().map { "$page $it" }.also { back() }
            }
        }
    }

    /** Today's pulse is out of it and the oxygen in it. */
    @Test
    fun `where the pulse and the oxygen of the night fall in the usual is told in whole words`() {
        aDay()
        val db = app.features.health.store.writableDatabase
        db.execSQL("UPDATE sleep SET avg_spo2 = 95 + (start / 86400) % 3")
        db.execSQL("UPDATE summaries SET resting_hr = 68, avg_spo2 = 96, min_spo2 = 91")
        for (back in 1L..20L) {
            val midnight = at(0, day = today.minusDays(back))
            put(
                "summaries", "ts" to midnight, "resting_hr" to 53 + back % 4, "avg_hr" to 71, "min_hr" to 48, "max_hr" to 131,
                "avg_spo2" to 96, "min_spo2" to 90, "updated_at" to midnight,
            )
        }
        atEverySize {
            listOf(Metric.HEART_RATE to R.string.ux_vital_resting, Metric.SPO2 to R.string.today_during_sleep).flatMap { (metric, name) ->
                Period.entries.flatMap { period ->
                    go(Route.MetricDetail(metric, period = period))
                    explain(activity.getString(name), activity.getString(R.string.ux_explain))
                    await { texts().any { "6 semanas antes" in it || "6 weeks before" in it } }
                    still().map { "$metric by the $period: $it" }.also { back() }
                }
            }
        }
    }

    /** All below it, which takes the most room. The further back the higher each number is, the most in the last days: so it is below whatever day this runs on. */
    @Test
    fun `where the averages of a week, a month and thirteen weeks fall in the usual is told in whole words`() {
        aDay()
        val db = app.features.health.store.writableDatabase
        db.execSQL("DELETE FROM sleep WHERE is_nap = 0")
        db.execSQL("UPDATE summaries SET resting_hr = 50")
        for (back in 0L..140L) {
            val level = ln(1.0 + back)
            val night = arrayOf<Pair<String, Number>>("start" to at(23, 28, today.minusDays(back + 1)), "end_ts" to at(6, 16, today.minusDays(back)))
            put("sleep", *night, "deep_min" to 80, "light_min" to 130 + 30 * level, "rem_min" to 90, "awake_min" to 6, "is_nap" to 0, "avg_hr" to 58, "avg_spo2" to 88 + 2.2 * level)
            put("hrv", *night, "rmssd" to 40 + 10 * level, "windows" to 90, "used" to 90, "account" to NightlyHrv.ACCOUNT)
            put("sleep_motion", *night, "seconds" to 24_000, "moving" to 300, "moves" to 40, "longest_still" to 3_000)
            put("breathing", *night, "rate" to 11 + 1.2 * level, "low" to 10 + 1.2 * level, "high" to 13 + 1.2 * level, "windows" to 82, "used" to 70)
            val midnight = at(0, day = today.minusDays(back))
            if (back > 0) put("summaries", "ts" to midnight, "resting_hr" to 50 + 6 * level, "avg_hr" to 71, "avg_spo2" to 96, "min_spo2" to 90, "updated_at" to midnight)
        }
        atEverySize {
            val found = mutableListOf<String>()
            fun look(page: String, averages: Int) {
                fun told() = parts().filter(::inWindow).map(::words).count { it.startsWith("Abaixo do seu normal para uma média") || it.startsWith("Below your usual for an average") }
                await { told() == averages }
                assertEquals("averages told on $page", averages, told())
                still().forEach { found += "$page: $it" }
            }
            go(Tab.TRENDS)
            for (range in listOf(R.string.h_trend_week, R.string.h_trend_month, R.string.traxk_trend_quarter).map(activity::getString)) {
                tap(range)
                look("Histórico by the $range", 3)
            }
            val about = activity.getString(R.string.info_about, activity.getString(R.string.trends_hrv_title))
            nodes().first { inWindow(it) && words(it) == about }.config[SemanticsActions.OnClick].action?.invoke()
            await { texts().any { "6 semanas antes" in it || "6 weeks before" in it } }
            look("the sheet about the variability", 3)
            back()
            for (period in listOf(Period.WEEK, Period.MONTH)) {
                go(Route.Sleep(period = period))
                explain(activity.getString(R.string.sleep_per_night), activity.getString(R.string.ux_explain))
                look("Sono by the $period", 4)
                back()
                for (metric in listOf(Metric.HEART_RATE, Metric.SPO2)) {
                    go(Route.MetricDetail(metric, period = period))
                    look("$metric by the $period", 1)
                    back()
                }
            }
            found
        }
    }

    /** All out of it. The further back the more deep sleep, REM and time awake a night has, the most in the last days: so it is whatever day this runs on. */
    @Test
    fun `where the average of each stage falls in the usual is told in whole words`() {
        aDay()
        app.features.health.store.writableDatabase.execSQL("DELETE FROM sleep WHERE is_nap = 0")
        for (back in 0L..80L) {
            val more = (14 * ln(1.0 + back)).roundToInt()
            val (deep, rem, awake) = listOf(62 + more, 65 + more, 10 + more)
            val light = 610 - 2 * more + (back * 7 % 31).toInt()
            val end = at(8, 30, today.minusDays(back))
            put(
                "sleep", "start" to end - (deep + light + rem + awake) * 60, "end_ts" to end, "deep_min" to deep, "light_min" to light, "rem_min" to rem,
                "awake_min" to awake, "is_nap" to 0, "avg_hr" to 58, "avg_spo2" to 96,
            )
        }
        atEverySize {
            listOf(Period.WEEK, Period.MONTH).flatMap { period ->
                go(Route.Sleep(period = period))
                val out = listOf("Abaixo do seu normal: ", "Acima do seu normal: ", "Below your usual: ", "Above your usual: ")
                fun told() = parts().filter(::inWindow).map(::words).filter { text -> out.any(text::startsWith) }
                await { told().size == 4 }
                assertEquals("stages out of the usual by the $period: ${told()}", 4, told().size)
                explain(activity.getString(R.string.sleep_stage_avgs), activity.getString(R.string.ux_explain))
                await { texts().any { "Uma noite curta tem menos REM" in it || "A short night has less REM" in it } }
                still().map { "Sono by the $period: $it" }.also { back() }
            }
        }
    }

    /** Below it, on a day whose kind is known: the longest that is said of a day. */
    @Test
    fun `where the stress of a day falls in the usual is told in whole words`() {
        aDay()
        app.features.health.store.writableDatabase.execSQL("UPDATE minutes SET stress = 26")
        for (back in 1L..41L) for (hour in 0..23) put("minutes", "ts" to at(hour, 30, today.minusDays(back)), "stress" to 40 + back % 3)
        atEverySize {
            Period.entries.flatMap { period ->
                go(Route.MetricDetail(Metric.STRESS, period = period))
                explain(activity.getString(if (period == Period.DAY) R.string.today_through_day else R.string.today_each_day), activity.getString(R.string.ux_explain))
                await { texts().any { "6 semanas antes" in it || "6 weeks before" in it } }
                val page = still()
                // What a touch tells stands over the line above the chart while it is there.
                if (period == Period.DAY) touched(activity.getString(R.string.h_stress), 0.5f)
                (page + badTexts()).distinct().map { "the stress by the $period: $it" }.also { back() }
            }
        }
    }

    /** The same of the pulse, with its own range, of three figures each; and what is told of it, and of what is behind the line. */
    @Test
    fun `where the pulse of a day falls in the usual is told in whole words`() {
        aDay()
        app.features.health.store.writableDatabase.execSQL("UPDATE minutes SET hr = 100, steps = 0")
        for (back in 1L..41L) for (hour in 0..23) put("minutes", "ts" to at(hour, 30, today.minusDays(back)), "hr" to 110 + back % 3)
        atEverySize {
            go(Route.MetricDetail(Metric.HEART_RATE))
            // To 112 on a working day. A day off is held against the days off only, which are fewer: to 113.
            val below = listOf("Abaixo do seu normal para as horas medidas: 110 a 11", "Below your usual for the hours measured: 110 to 11")
            await { written().any { text -> below.any(text::startsWith) } }
            assertTrue("the place of the day: ${written()}", written().any { text -> below.any(text::startsWith) })
            for (card in listOf(R.string.today_through_day, R.string.pulse_still)) explain(activity.getString(card), activity.getString(R.string.ux_explain))
            await { listOf("6 semanas antes" to "6 weeks before", "A faixa cinza" to "The grey band").all { (pt, en) -> texts().any { pt in it || en in it } } }
            val page = still()
            touched(activity.getString(R.string.h_heart_rate), 0.5f)
            (page + badTexts()).distinct().map { "the pulse of a day: $it" }.also { back() }
        }
    }

    /** All four out of it, which takes the most room in their tiles, and how that is told under them. The day before, as this one is already told by its evening. */
    @Test
    fun `where each stage of a night falls in the usual is told in whole words`() {
        aDay()
        app.features.health.store.writableDatabase.execSQL("UPDATE sleep SET deep_min = 40, light_min = 322, rem_min = 40, awake_min = 95 WHERE end_ts = ${at(6, 16, today.minusDays(1))}")
        atEverySize {
            go(Route.Sleep(today.minusDays(1)))
            explain(activity.getString(R.string.stage_usual), activity.getString(R.string.ux_explain))
            await { texts().any { "6 semanas anteriores" in it || "6 weeks before" in it } }
            assertEquals(activity.getString(R.string.stage_usual), 4, written().filter { it.startsWith("Abaixo do seu") || it.startsWith("Acima do seu") || it.startsWith("Below your") || it.startsWith("Above your") }.distinct().size)
            val page = still().map { "the night: $it" }
            back()
            tap(activity.getString(R.string.day_previous))
            assertSees(activity.getString(R.string.day_stage_awake))
            page + still().map { "Hoje: $it" }
        }
    }

    /** At the top of Hoje while the band is away, and in the window about the last sync: what is going on, and what can be done about it. */
    @Test
    fun `the state of the band is whole beside its button`() {
        val away = LinkState.Waiting(LinkError.TIMEOUT, retryAtMillis = Long.MAX_VALUE)
        val states = listOf(LinkState.Idle, LinkState.Connecting, away, LinkState.Connected())
        atEverySize {
            (states.map { it to true } + (LinkState.Idle to false)).flatMap { (link, ready) ->
                activity.setContent {
                    OpenMemeBandTheme(reduceMotion = true) {
                        Box(Modifier.padding(16.dp)) { TodaySyncCard(link, ActivitySyncer.Status(), {}, {}, onDetails = {}, onSetup = if (ready) null else ({})) }
                    }
                }
                settle(300)
                still().map { "$link, ${if (ready) "set up" else "not set up"}: $it" }
            }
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
                "emergência" to "não respondeu sobre contatos de emergência", "noturno" to "não tem modo noturno",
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

    @Test
    fun `how long ago it was keeps its number with its word`() {
        val then = System.currentTimeMillis() / 1000 - 19 * 3600
        app.features.health.store.putExternal(listOf(ExternalRow("p", "pressure", then, then, null, 121.0, 78.0, app = "com.cuff")), 1)
        atEverySize {
            go(Route.SettingsSub(SettingsPage.OTHER_APPS))
            await { sees("há 19 horas") || sees("19 hours ago") }
            badTexts()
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

    /** With every hour it has room for, and with one less, when there is one more to add. Those of two digits in AM and PM are the widest. */
    @Test
    fun `the hours at which the band asks about the night are whole`() {
        val hours = List(SleepDiaryReminder.MOST) { 12 + it to 40 }
        band.sleepQuestion.on = true
        band.sleepQuestion.times = hours
        atEach(sizes.filter { !it.bold || it.width == 320 }) { size ->
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
            go(Route.SettingsSub(SettingsPage.DIARY_REMINDER))
            assertSees("12:40 PM")
            assertSees("A pulseira guarda até 12 horários.")
            tap("Como funciona")
            assertWhole("the question with all its hours at $size")
            assertEquals("not named at $size", emptyList<String>(), unnamed())
            tap("Remover 11:40 PM")
            assertSees("Adicionar horário")
            assertSees("Confirmado pela pulseira")
            assertWhole("the question with room for one more hour at $size")
            back()
            go(Tab.BAND)
            assertRow("Lembrete do diário de sono", "10:40 PM")
            assertWhole("the hours on Controle at $size")
            band.sleepQuestion.times = hours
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
            listOf("Pressão arterial", "Leituras diárias", "Ocorrências notadas pela pulseira", "Diário: como foi a noite e os fatores").forEach(::tap)
            assertSees("Saturação baixa")
            assertSees("Se você toma remédio para a pressão, escreva qual e a que horas. O médico precisa saber.")
            assertWhole("the choices of the report")
            tap("Revisar relatório")
            assertSees("Frequência alta · 10:10 – 12:50 · limite de 100 bpm · até 128 bpm")
            assertWhole("the report")
        }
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

    /** The button that adds to a list stays at the foot of its page, two lines high with the largest text. */
    @Test
    fun `a message at the bottom covers no button there`() {
        repeat(BandCodes.MAX_CODES) { app.features.qrCodes.add("Código $it", "Texto do código $it", "QR_CODE") }
        atEach(listOf(Size(1f), Size(2f, width = 320, bold = true))) { size ->
            go(Route.QrCodes)
            tap("Adicionar código")
            assertSees(app.getString(R.string.qrc_full, BandCodes.MAX_CODES))
            assertWhole("QR codes at $size")
        }
    }

    private companion object {
        const val KEY = "00112233445566778899aabbccddeeff"
    }
}
