package club.touchtech.openmemeband.ui

import android.Manifest
import android.content.ContentValues
import android.provider.Settings
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.BedtimeReminder
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.ReadinessFeedbackStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TrainingPlanStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.WorkoutSuggestionStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.Felt
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.SelfTrial
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Buttons that only show up with particular data: each is pressed, and what it promises is looked for. */
class RareButtonsTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val db get() = app.features.health.store.writableDatabase

    private fun put(table: String, vararg values: Pair<String, Any>) {
        val row = ContentValues()
        values.forEach { (k, v) -> if (v is Double) row.put(k, v) else row.put(k, (v as Number).toLong()) }
        db.insertOrThrow(table, null, row)
    }

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds
    private fun s(id: Int, vararg args: Any) = activity.getString(id, *args).replace('\u00a0', ' ')

    private fun sleep(start: Long, minutes: Int, nap: Boolean = false) {
        val end = start + minutes * 60
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, end, offset(end), minutes / 5, minutes - minutes / 5, 0, 0, if (nap) null else 80, 55, 96, nap),
            listOf(HealthStore.Stage(start, start + minutes / 5 * 60, SleepStage.DEEP), HealthStore.Stage(start + minutes / 5 * 60, end, SleepStage.LIGHT)),
            "file$start",
        )
    }

    /** [count] nights ending this morning, with variability and resting heart rate. */
    private fun nights(count: Int) = repeat(count) { i ->
        val start = at(today.minusDays(i + 1L), 23, 10)
        sleep(start, 420 + i % 3 * 10)
        put("hrv", "start" to start, "end_ts" to start + 25_200, "tz" to offset(start), "rmssd" to 40.0 + i % 5, "windows" to 60, "used" to 60, "account" to NightlyHrv.ACCOUNT)
        val midnight = at(today.minusDays(i.toLong()), 0)
        put("summaries", "ts" to midnight, "tz" to offset(midnight), "steps" to 6000 + i, "resting_hr" to 55 + i % 3, "active_kcal" to 300)
    }

    private fun workout(start: Long, vararg more: Pair<String, Any>) =
        put("workouts", "start" to start, "end_ts" to start + 1800, "tz" to offset(start), "sport" to 1, "file_subtype" to 1, "duration_s" to 1800, "avg_hr" to 120, *more)

    @Test
    fun `the bedtime reminder is told in the phone's own clock and can be turned off`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        try {
            nights(15)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            open()
            assertSees("12 AM 6 12 PM 6 12 AM")
            tap("Todas")
            tap(s(R.string.phase9_routine_title))
            assertSees("PM")
            val twentyFour = texts().filter { Regex("\\b\\d{1,2}:\\d{2}\\b(?!\\s?(AM|PM))").containsMatchIn(it) }
            assertEquals(emptyList<String>(), twentyFour)
            tap("Lembrete para dormir")
            assertTrue("not turned on", await { BedtimeReminder.enabled(app) })
            tap("Lembrete para dormir")
            assertTrue("still on", await { !BedtimeReminder.enabled(app) })
        } finally {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        }
    }

    @Test
    fun `the hour of the bedtime reminder is chosen on the clock, as any other`() {
        nights(15)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        open()
        tap("Todas")
        tap("Rotina para dormir")
        assertSees("Hora do lembrete 21:00")
        tap("Hora do lembrete")
        tap("22 horas")
        tap("OK")
        assertSees("Hora do lembrete 22:00")
        assertFalse("nobody asked to be reminded yet", BedtimeReminder.enabled(app))
        tap("Lembrete para dormir")
        assertTrue(await { BedtimeReminder.enabled(app) })
        assertEquals(22 * 60, BedtimeReminder.minute(app))
        // While it is on, another hour is one that it rings at, with nothing more to press.
        tap("Hora do lembrete")
        tap("23 horas")
        tap("OK")
        assertTrue("${BedtimeReminder.minute(app)}", await { BedtimeReminder.minute(app) == 23 * 60 })
        assertTrue(BedtimeReminder.enabled(app))
    }

    @Test
    fun `without a birthday the effort card leads to the profile`() {
        nights(2)
        open()
        runBlocking { app.features.update { it.copy(profile = null) } }
        assertSees(s(R.string.effort_no_zones))
        tap(s(R.string.effort_open_profile))
        assertSees(s(R.string.settings_profile))
    }

    @Test
    fun `the birthday is chosen in the calendar, in a year that has come`() {
        val month = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", Locale.forLanguageTag("pt-BR"))
        val born = today.minusYears(1).withDayOfMonth(15)
        open()
        runBlocking { app.features.update { it.copy(profile = it.profile?.copy(birthday = today)) } }
        go(Route.SettingsSub(SettingsPage.PROFILE))
        tap("Editar perfil e metas")
        tap("Data de nascimento")
        tap(month.format(today).replaceFirstChar(Char::titlecase))
        assertSees("${born.year}")
        assertFalse("nobody was born in a year to come", sees("${today.year + 1}"))
        tap("${born.year}")
        tap("15 de ${month.format(born)}")
        tap("OK")
        tap("Salvar")
        assertTrue("kept ${app.features.state.value.profile}", await { app.features.state.value.profile?.birthday == born })
    }

    @Test
    fun `calories lead to the workout they came from`() {
        val start = at(today.minusDays(1), 10)
        workout(start, "kcal" to 200)
        val midnight = at(today.minusDays(1), 0)
        put("summaries", "ts" to midnight, "tz" to offset(midnight), "active_kcal" to 350, "steps" to 3000)
        open()
        go(Route.MetricDetail(Metric.CALORIES, today.minusDays(1)))
        assertSees(s(R.string.today_sources))
        tap("10:00 · 30 min")
        assertSees("Exportar")
    }

    @Test
    fun `the day closes to a strip and opens again moment by moment`() {
        nights(1)
        open()
        tap(s(R.string.ux_day_close))
        assertGone(s(R.string.ux_day_close))
        tap(s(R.string.ux_day_open))
        assertSees(s(R.string.ux_day_close))
    }

    @Test
    fun `a day of the week's list opens that day`() {
        // Not in even steps: then the week's average is what its middle day has, and on a Wednesday that is the day looked for.
        for (i in 0L..13L) put("summaries", "ts" to at(today.minusDays(i), 0), "tz" to offset(at(today.minusDays(i), 0)), "steps" to 4321 + i * i)
        open()
        go(Route.MetricDetail(Metric.STEPS, today.minusDays(7)))
        tap("Semana")
        assertSees("4.370")
        tap(texts().first { "4.370" in it && it.length > 5 })
        assertSees("Por hora")
    }

    /** What was said of the last fourteen mornings: six of the nights were short, and nothing else was ever out of the usual. */
    private fun twoWeeks(felt: (short: Boolean) -> Felt) = (1L..14).forEach { back ->
        val short = back in setOf(1L, 3L, 6L, 10L, 11L, 12L)
        val parts = Factor.entries.map { Readiness.Part(it, if (it == Factor.SLEEP && short) 30 else 75, Readiness.DEFAULT_WEIGHTS.getValue(it)) }
        ReadinessFeedbackStore.setAnswer(app, today.toEpochDay() - back, Readiness.Score(75, Readiness.Level.READY, parts, null), felt(short))
    }

    private fun answers(id: Int, missing: Int, vararg more: Any) = activity.resources.getQuantityString(id, missing, missing, *more).replace('\u00a0', ' ')

    @Test
    fun `short nights that were felt offer other weights, which can be taken or refused`() {
        nights(16)
        // Not the standard ones: an offer was taken before, and going back goes back to these.
        val before = Readiness.DEFAULT_WEIGHTS + mapOf(Factor.HRV to 30, Factor.SLEEP to 35)
        ReadinessFeedbackStore.setWeights(app, before, 0)
        twoWeeks { short -> if (short) Felt.WORSE else Felt.SAME }
        open()
        tap(s(R.string.ux_dial_recovery))
        // Of 30, 35 and 15: no training was recorded, and the other three share its part.
        fun shares() = texts().mapNotNull { Regex("de 100 · (\\d+)% da pontuação").find(it)?.groupValues?.get(1)?.toInt() }
        assertTrue("${shares()}", await { shares() == listOf(38, 44, 19) })
        val offer = s(R.string.ready_offer, 6, 14)
        assertSees(offer)
        assertSees("Passar 20 pontos de peso de “VFC da noite” para “Horas de sono”")
        tap(s(R.string.ready_not_now))
        assertGone(offer)
        assertSees(answers(R.plurals.ready_left, 14))
        assertEquals(before, ReadinessFeedbackStore.weights(app))
        ReadinessFeedbackStore.setWeights(app, before, 0)
        assertSees(offer)
        // Twice before the page has gone on: a second change would leave only the new weights to go back to.
        val take = find(s(R.string.ready_apply), ::inFront) { it.config.getOrNull(SemanticsActions.OnClick) != null }.config[SemanticsActions.OnClick].action!!
        repeat(2) { take() }
        settle(600)
        assertGone(offer)
        assertTrue(before != ReadinessFeedbackStore.weights(app))
        assertTrue("the score on the page goes by them: ${shares()}", await { shares() == listOf(13, 69, 19) })
        tap(s(R.string.band_undo))
        assertTrue(await { before == ReadinessFeedbackStore.weights(app) })
        // Taken once more, and the sheet closed: it can still be undone, now from the page.
        ReadinessFeedbackStore.setWeights(app, before, 0)
        assertSees(offer)
        tap(s(R.string.ready_apply))
        tap(s(R.string.sheet_handle))
        assertGone(s(R.string.sheet_handle))
        assertTrue(before != ReadinessFeedbackStore.weights(app))
        tap(s(R.string.band_undo))
        assertTrue(await { before == ReadinessFeedbackStore.weights(app) })
    }

    @Test
    fun `mornings that bring no other weights say what came of them, and how many the next look takes`() {
        nights(16)
        open()
        tap(s(R.string.ux_dial_recovery))
        assertSees(answers(R.plurals.ready_left, 14))
        tap(s(R.string.ready_same))
        assertSees(answers(R.plurals.ready_left, 13))
        twoWeeks { Felt.SAME }
        assertSees(answers(R.plurals.ready_looked, 13, 14, 14))
        // Tapped again, the answer is taken back.
        tap(s(R.string.ready_same))
        assertSees(answers(R.plurals.ready_looked, 14, 14, 14))
        // Every morning a little better than the number says so of no input.
        twoWeeks { Felt.BETTER }
        assertSees(answers(R.plurals.ready_looked, 14, 0, 14))
    }

    @Test
    fun `the classic Hoje leads to the band`() {
        nights(3)
        open()
        runBlocking { app.features.update { it.copy(todayClassic = true) } }
        assertSees(s(R.string.traxk_today_customize))
        tap(s(R.string.today_band_button))
        assertGone(s(R.string.traxk_today_customize))
        runBlocking { app.features.update { it.copy(todayClassic = false) } }
    }

    @Test
    fun `a tip whose day came can wait a week or be answered`() {
        val day = today.toEpochDay()
        WellbeingStore.save(app, Wellbeing.Tip("a", "Sem tela na cama", day - 7, day))
        open()
        assertSees(s(R.string.traxk_tip_ask))
        tap(s(R.string.traxk_tip_later))
        assertGone(s(R.string.traxk_tip_ask))
        assertEquals(day + 7, WellbeingStore.tips(app).single().review)
        WellbeingStore.save(app, Wellbeing.Tip("a", "Sem tela na cama", day - 7, day))
        go(Route.Tips())
        tap(s(R.string.traxk_tip_helped))
        assertSees(s(R.string.traxk_tip_done))
        tap(s(R.string.traxk_tip_delete))
        assertEquals(0, WellbeingStore.tips(app).size)
        assertGone(s(R.string.traxk_tip_done))
    }

    @Test
    fun `a hidden night comes back, and a corrected one returns to what it was`() {
        nights(1)
        open()
        go(Route.Sleep())
        tap(s(R.string.traxk_mark_action))
        tap(s(R.string.traxk_mark_hidden))
        tap(s(R.string.traxk_mark_hidden_action, 1))
        tap(s(R.string.traxk_mark_restore))
        assertSees("Sua noite")
        tap(s(R.string.traxk_mark_action))
        tap(s(R.string.traxk_mark_nap))
        assertGone("Sua noite")
        tap(s(R.string.traxk_mark_action))
        tap(s(R.string.traxk_mark_clear))
        assertSees("Sua noite")
    }

    @Test
    fun `a nap opens its stages and can be corrected`() {
        nights(1)
        sleep(at(today, 0, 5) - 86_400 + 14 * 3600 - 300, 50, nap = true)
        sleep(at(today.minusDays(2), 23), 420)
        open()
        go(Route.Sleep(today.minusDays(1)))
        assertSees("14:00 → 14:50")
        tap("14:00 → 14:50")
        assertSees("Profundo 10 min")
        tap(s(R.string.traxk_mark_action))
        assertSees(s(R.string.traxk_mark_title))
    }

    @Test
    fun `the readings of a night have a table`() {
        nights(1)
        open()
        go(Route.Sleep())
        tap(s(R.string.ux_sleep_readings))
        tap(s(R.string.traxk_table_open))
        assertSees("23:10")
        assertSees("Profundo")
    }

    @Test
    fun `nights with and without a habit can be listed and hidden`() {
        nights(12)
        repeat(10) {
            SleepDiaryStore.save(app, today.toEpochDay() - it, SleepDiaryStore.Entry(quality = 3, energy = 3, factors = if (it % 2 == 0) setOf("caffeine", "atypical") else emptySet()))
        }
        open()
        go(Route.Sleep())
        tap(s(R.string.ux_sleep_compare))
        tap(s(R.string.traxk_evidence_show_nights))
        tap(s(R.string.traxk_evidence_hide_nights))
        assertSees(s(R.string.traxk_evidence_show_nights))
        tap(s(R.string.traxk_sleep_cmp_include_atypical))
        tap(s(R.string.traxk_sleep_cmp_exclude_atypical))
        assertSees(s(R.string.traxk_sleep_cmp_include_atypical))
    }

    @Test
    fun `the last time of an exercise is shown, and the band's record of the same hour opens`() {
        val start = at(today.minusDays(2), 18)
        val now = at(today.minusDays(1), 18)
        fun session(at: Long, kg: Double) =
            StrengthLog.Session(at.toString(), at, listOf(StrengthLog.Exercise("Supino", listOf(StrengthLog.Entry(8, kg, at + 600)))))
        StrengthLogStore.change(app, start) { session(start, 40.0) }
        StrengthLogStore.change(app, now) { session(now, 42.5) }
        workout(now)
        open()
        go(Route.StrengthSession(now))
        tap(s(R.string.later_more))
        type(s(R.string.traxk_strength_exercise), "Supino")
        assertSees("Da última vez: 8")
        assertSees(s(R.string.traxk_strength_recorded))
        tap("30:00")
        assertSees("Exportar")
    }

    /** Its note and the way to delete it stay, in case the set was only taken out to be written down again. */
    @Test
    fun `a session left without sets on its page stays until it is deleted there`() {
        val now = at(today.minusDays(1), 18)
        StrengthLogStore.change(app, now) { StrengthLog.add(it, "Supino", StrengthLog.Entry(8, 40.0, now + 600)) }
        open()
        go(Route.StrengthSession(now))
        tap("1. 8 × 40 kg")
        tap(s(R.string.traxk_strength_remove_set))
        assertTrue(await { StrengthLogStore.sessions(app).single().setCount == 0 })
        assertGone("8 × 40 kg")
        assertSees(s(R.string.traxk_plan_field_note))
        assertSees(s(R.string.traxk_strength_delete))
    }

    private fun walk() {
        val start = at(today.minusDays(1), 9)
        repeat(20) { put("minutes", "ts" to start + it * 60, "tz" to offset(start), "steps" to 115, "distance" to 80, "active_kcal" to 5, "hr" to 105) }
    }

    @Test
    fun `a walk that was noticed can be added, and taken out again`() {
        walk()
        open()
        tap("Treinos")
        assertSees(s(R.string.traxk_suggest_title))
        tap(s(R.string.traxk_suggest_add))
        assertGone(s(R.string.traxk_suggest_title))
        val added = app.features.health.store.workoutsIn(0, Long.MAX_VALUE / 2).single()
        go(Route.Workout(added.start))
        tap(s(R.string.traxk_suggest_undo))
        assertTrue(await { app.features.health.store.workoutsIn(0, Long.MAX_VALUE / 2).isEmpty() })
        assertSees(s(R.string.traxk_suggest_title))
    }

    @Test
    fun `a walk that was no workout is not offered again`() {
        walk()
        open()
        tap("Treinos")
        tap(s(R.string.traxk_suggest_dismiss))
        assertGone(s(R.string.traxk_suggest_title))
        assertEquals(1, WorkoutSuggestionStore.dismissed(app).size)
    }

    @Test
    fun `how much of a route is hidden is remembered`() {
        val start = at(today.minusDays(1), 10)
        workout(start)
        repeat(40) { put("route", "workout" to start, "ts" to start + it * 30, "lat" to -23.5 + it * 0.0005, "lon" to -46.6, "source" to 0) }
        open()
        go(Route.Workout(start))
        tap("Exportar e privacidade da rota")
        assertSees(s(R.string.traxk_route_privacy_title))
        tap(s(R.string.traxk_route_privacy_250))
        assertEquals(250.0, club.touchtech.openmemeband.health.RoutePrivacyStore.load(app).defaultTrimMeters, 0.0)
    }

    /** Eighty nights ending this morning, all much alike but those whose number, from the last one back, is [strained]. */
    private fun nightsBut(strained: (Int) -> Boolean) = repeat(80) { i ->
        val start = at(today.minusDays(i + 1L), 23, 10)
        sleep(start, 420 + i % 3 * 10)
        put("hrv", "start" to start, "end_ts" to start + 25_200, "tz" to offset(start), "rmssd" to if (strained(i)) 12.0 else 40.0 + i % 5, "windows" to 60, "used" to 60, "account" to NightlyHrv.ACCOUNT)
        val midnight = at(today.minusDays(i.toLong()), 0)
        put("summaries", "ts" to midnight, "tz" to offset(midnight), "steps" to 6000, "resting_hr" to if (strained(i)) 85 else 55 + i % 3, "active_kcal" to 300)
    }

    @Test
    fun `every strained night can be listed and explained`() {
        // Six nights far from the usual, a week apart, after a quiet month.
        nightsBut { it % 7 == 3 && it < 42 }
        open()
        go(Route.Discoveries)
        val reason = s(R.string.disc_sentinel_yes)
        assertTrue(await { texts().count { it == reason } == 5 })
        tap("Mostrar todos os 6")
        assertTrue(await { texts().count { it == reason } == 6 })
        tap(reason)
        assertTrue(await { DiscoveryStore.read(app).reasons.values.singleOrNull() == true })
    }

    /** The same thing had to be said twice: here that there was a reason, and night by night in the diary that they weren't usual ones. */
    @Test
    fun `the days of an alert with a reason are marked from there, and it isn't asked again`() {
        nightsBut { it in 10..12 }
        open()
        go(Route.Discoveries)
        assertSees(s(R.string.disc_sentinel_yes))
        assertFalse("${texts()}", sees(s(R.string.disc_sentinel_mark)))
        tap(s(R.string.disc_sentinel_yes))
        tap(s(R.string.disc_sentinel_mark))
        tap("Doente")
        tap("Marcar ")
        assertSees(s(R.string.disc_sentinel_marked))
        assertEquals(LifeMode.SICK to today.toEpochDay().let { it - 12..it - 10 }, LifeModeStore.periods(app).single().let { it.mode to it.from..it.to })
        assertFalse("${texts()}", sees(s(R.string.disc_sentinel_mark)) || s(R.string.disc_sentinel_yes) in texts())
    }

    @Test
    fun `an alert on days that were marked before isn't asked about at all`() {
        nightsBut { it in 10..12 }
        SleepDiaryStore.save(app, today.toEpochDay() - 11, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        open()
        go(Route.Discoveries)
        assertSees(s(R.string.disc_sentinel_marked))
        assertFalse("${texts()}", s(R.string.disc_sentinel_yes) in texts())
        // The rest of the days can still be marked.
        assertSees(s(R.string.disc_sentinel_mark))
    }

    @Test
    fun `a planned workout can be tied to the one recorded another day`() {
        val start = at(today.minusDays(1), 10)
        workout(start)
        TrainingPlanStore.save(app, listOf(TrainingPlan.Session("p", today.toEpochDay(), null, 6, 30, null)))
        open()
        go(Route.TrainingCalendar)
        tap("Ciclismo ao ar livre")
        assertSees(s(R.string.traxk_plan_link))
        tap("Corrida ao ar livre Ontem")
        tap("Salvar")
        assertTrue(await { TrainingPlanStore.sessions(app).single().let { it.workout == start && it.status == TrainingPlan.Status.DONE } })
    }

    @Test
    fun `what goes to the assistant can be read and cut before it goes`() {
        nights(3)
        open()
        go(Route.Sleep())
        tap(s(R.string.traxk_ai_sleep))
        tap(s(R.string.traxk_ai_preview))
        assertSees("mean_heart_rate_bpm")
        assertSees("deep_minutes")
        tap(s(R.string.traxk_ai_cat_heart))
        assertGone("mean_heart_rate_bpm")
        tap(s(R.string.traxk_ai_cat_stages))
        assertGone("deep_minutes")
        assertSees("mean_spo2_percent")
    }

    @Test
    fun `the length picked for a breathing exercise is told as picked`() {
        open()
        go(Route.Breathing)
        tap("10 min")
        val lengths = nodes().filter { words(it).endsWith(" min") && it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
        assertEquals(listOf("10 min"), lengths.filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words))
    }

    private fun trial(firstDay: Long) = DiscoveryStore.Trial("t", "caffeine", SelfTrial.plan(NightMetric.SLEEP_MINUTES, firstDay, SelfTrial.MIN_BLOCKS, 1, 7))

    @Test
    fun `a night off the plan of a trial can be marked`() {
        nights(5)
        DiscoveryStore.save(app, trial(today.toEpochDay() - 3))
        open()
        go(Route.Discoveries)
        assertSees(s(R.string.disc_trial_followed))
        tap(s(R.string.disc_trial_followed))
        assertTrue(await { DiscoveryStore.read(app).trials.single().notFollowed.size == 1 })
    }

    @Test
    fun `a finished trial gives its answer and can be deleted`() {
        nights(20)
        DiscoveryStore.save(app, trial(today.toEpochDay() - 14))
        open()
        go(Route.Discoveries)
        assertGone(s(R.string.disc_trial_stop))
        tap(s(R.string.disc_trial_delete))
        assertSees(s(R.string.disc_trial_delete_title))
        tap(s(R.string.disc_trial_delete))
        assertTrue(await { DiscoveryStore.read(app).trials.isEmpty() })
    }
}
