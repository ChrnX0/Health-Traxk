package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.health.PersonalAlertNotifier
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.inTheMiddleOfTheNight
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import club.touchtech.openmemeband.ui.trends.NightStoryViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** What is usual for the user is one thing, wherever it is said: how long they sleep, when they go to bed, how much they walk. */
class UsualTest : InTheMorning() {
    private val today get() = LocalDate.now()
    private val page get() = ViewModelProvider(activity)[NewTodayViewModel::class.java]

    /** A night away from home counts as one the user marked with [factor]. The database is kept for the whole process, with the app of the first test. */
    private fun mark(back: Long, factor: SleepDiaryStore.Factor = SleepDiaryStore.Factor.TRAVEL) = setOf(app, store.context).forEach {
        SleepDiaryStore.save(it, today.toEpochDay() - back, SleepDiaryStore.Entry(factors = setOf(factor.key)))
    }

    /** A week of four hours a night away from home, and [home] of the user's own nights since: 23:00 to 06:00. */
    private fun backFromATrip(home: Long) {
        for (back in 0L until home) night(back, "23:00" to "06:00")
        for (back in home until home + 7) night(back, "02:00" to "06:00")
    }

    /** The first text on screen with all of [words] in it. */
    private fun said(vararg words: String): String {
        fun found() = texts().firstOrNull { text -> words.all { it in text } }
        await { found() != null }
        return found() ?: "nothing with ${words.toList()} in ${texts().distinct().take(80)}"
    }

    /** What is written under [title]. */
    private fun under(title: String): String {
        await { title in texts() }
        return texts().let { it.getOrNull(it.indexOf(title) + 1) }.orEmpty()
    }

    private fun onTheBand() = app.features.traxk.night(Instant.now().epochSecond).second.optInt("u")

    /** The morning's notices are posted. */
    private fun tellTheMorning() {
        for (notice in listOf("morning_notification", "sleep_briefing")) app.getSharedPreferences(notice, Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        MorningNotification.maybeNotifyLatestNight(app, store)
        SleepBriefing.deliver(app)
    }

    /** How long the user usually sleeps and from when, as each place tells it. */
    private fun everywhere(): String {
        tellTheMorning()
        val away = listOf(told(41081).substringBefore(" The night"), told(17).lines().last(), "${onTheBand()} minutes on the band")
        open()
        tap("Ver medições e referências")
        val hoje = listOf(said("Seu normal", " – "), said("nas 6 semanas anteriores"), "from ${page.cached(today)?.facts?.bedtimeMinute} on the ribbon")
        tap("Alça do painel")
        go(Route.Discoveries)
        val discoveries = said("Sono: ", "No seu normal")
        go(Route.Sleep())
        tap("Comparar com outras noites")
        val sleep = listOf(discoveries, said("nas 6 semanas anteriores"), said("Início habitual do sono"))
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        return (away + hoje + sleep + under("Tempo de sono usual") + under("Horário usual de dormir")).joinToString("\n")
    }

    private val ownNights = """
        Sleep duration was within your usual (6h 40m to 7h 20m). Sleep started near your usual bedtime.
        Your usual: 6h 40m to 7h 20m (8 nights).
        420 minutes on the band
        Seu normal: 6h 40m – 7h 20m
        Seu normal: 6h 40m a 7h 20m · 8 noites nas 6 semanas anteriores
        from 1380 on the ribbon
        Sono: 7h 00m. No seu normal: 6h 40m a 7h 20m
        Seu normal: 6h 40m a 7h 20m · 8 noites nas 6 semanas anteriores
        Início habitual do sono às 23:00 · 8 noites
        6h 40m a 7h 20m, a partir de 8 dias
        23:00, a partir de 8 dias
    """.trimIndent()

    @Test
    fun `a trip marked in the diary changes nothing of what is usual, wherever it is said`() {
        backFromATrip(home = 9)
        for (back in 9L..15) mark(back)
        assertEquals(ownNights, everywhere())
    }

    @Test
    fun `nor does one told by turning the travel mode on`() {
        backFromATrip(home = 9)
        LifeModeStore.save(app, LifeModes.Period("trip", LifeMode.TRAVEL, today.toEpochDay() - 15, today.toEpochDay() - 9))
        assertEquals(ownNights, everywhere())
    }

    @Test
    fun `marking the nights of a trip moves the usual bedtime on the open page`() {
        backFromATrip(home = 6)
        open()
        assertTrue(await { page.cached(today)?.facts?.bedtimeMinute == 2 * 60 })
        for (back in 6L..12) mark(back)
        assertTrue("${page.cached(today)?.facts}", await { page.cached(today)?.facts?.bedtimeMinute == 23 * 60 })
        assertSees("Hora de dormir 23:00")
    }

    @Test
    fun `the diary tells that a trip turned on makes the night an unusual one by itself`() {
        backFromATrip(home = 6)
        LifeModeStore.save(app, LifeModes.Period("trip", LifeMode.TRAVEL, today.toEpochDay() - 12, today.toEpochDay() - 6))
        open()
        go(Route.Sleep(today.minusDays(6)))
        tap("Adicionar detalhes")
        assertSees("O modo Viagem estava ligado neste dia")
        go(Route.Sleep(today.minusDays(5)))
        tap("Adicionar detalhes")
        assertSees("Marcar esta noite como atípica")
        assertGone("O modo Viagem estava ligado")
    }

    @Test
    fun `days without the band don't change what was usual before the last night`() {
        for (back in 5L..11) night(back, "23:00" to "06:00")
        for (back in 12L..18) night(back, "01:00" to "06:00")
        assertEquals("on the band", 5 * 60 + 53, onTheBand())
        open()
        go(Route.Sleep(today.minusDays(5)))
        tap("Comparar com outras noites")
        assertEquals("Seu normal: 3h 32m a 8h 14m · 13 noites nas 6 semanas anteriores", said("nas 6 semanas anteriores"))
        assertEquals("Início habitual do sono às 01:00 · 13 noites", said("Início habitual do sono"))
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertEquals("3h 32m a 8h 14m, a partir de 13 dias", under("Tempo de sono usual"))
        assertEquals("01:00, a partir de 13 dias", under("Horário usual de dormir"))
    }

    @Test
    fun `in the evening Hoje tells the usual sleep that the other pages have`() {
        clockReads(22)
        // For two weeks now two hours shorter than before.
        for (back in 0L..14) night(back, "23:00" to "05:00")
        for (back in 15L..44) night(back, "23:00" to "07:00")
        open()
        assertEquals("Você costuma dormir 7h 32m", said("Você costuma dormir", "h "))
        go(Route.Sleep())
        tap("Comparar com outras noites")
        assertEquals("Seu normal: 5h 34m a 9h 31m · 42 noites nas 6 semanas anteriores", said("nas 6 semanas anteriores"))
    }

    @Test
    fun `short nights are told though the ones of an illness were shorter still`() {
        for (back in 0L..2) night(back, "00:30" to "06:00")
        for (back in 3L..10) night(back, "23:00" to "06:00")
        for (back in 11L..19) {
            night(back, "02:00" to "06:00")
            mark(back, SleepDiaryStore.Factor.ILLNESS)
        }
        // The band has gone on counting since: the night is over.
        store.putMinutes(0, List(60) { MinuteSample(at("07:30") + it * 60L, heartRate = 60) })
        PersonalAlertNotifier.change(app) { PersonalAlertNotifier.Choices(setOf(PersonalAlerts.Kind.SHORT_SLEEP), days = 3) }
        PersonalAlertNotifier.check(app, store)
        assertTrue("told: ${told(41340)}", "for 3 nights" in told(41340))
    }

    /**
     * Twelve nights of the user's own before the last one, 50 to 54 bpm at rest and an HRV of 45 to 57 ms, and before them a week [marked] as ill
     * with 66 bpm and 25 ms.
     */
    private fun backFromAnIllness(marked: Boolean) {
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        for (back in 0L..19) {
            val ill = back >= 13
            night(back, "23:00" to "06:00")
            store.putHrv(HealthStore.Hrv(at("23:00", back), at("06:00", back), offset, if (ill) 25.0 else 45.0 + back * 3 % 7 * 2, 84, 84), "night${at("23:00", back)}")
            store.putSummary(DailySummary(at("00:00", back), offset, restingHr = if (ill) 66 else 50 + (back % 5).toInt()), Instant.now().epochSecond)
        }
        if (marked) markTheIllness()
    }

    private fun markTheIllness() {
        for (back in 13L..19) mark(back, SleepDiaryStore.Factor.ILLNESS)
    }

    /** The two ends of what [text] says is usual, as "49–55": each page has its own words around them. */
    private fun ends(text: String): String =
        Regex("""(\d+)(?: bpm| ms)?(?: a | – |–)(\d+)""").find(text.substringAfter("normal"))?.destructured?.let { (low, high) -> "$low–$high" } ?: text

    @Test
    fun `the usual heart rate and variability of the night are one range, wherever they are said`() {
        backFromAnIllness(marked = true)
        val band = app.features.traxk.night(Instant.now().epochSecond).second
        assertEquals("the middle of it, on the band", "52 bpm and 51 ms", "${band.optInt("hu")} bpm and ${band.optInt("vu")} ms")
        val told = mutableMapOf<String, String>()
        open()
        tap("Ver medições e referências")
        told["the measures on Hoje"] = "${ends(said("nas 6 semanas", " bpm"))} and ${ends(said("nas 6 semanas", " ms"))}"
        dropScreen()
        open()
        tap("Recuperação")
        told["the recovery score"] = "${ends(said("FC em repouso ", "seu normal"))} and ${ends(said("VFC ", "seu normal"))}"
        go(Route.Discoveries)
        told["the discoveries"] = "${ends(said("Repouso: ", "seu normal"))} and ${ends(said("VFC: ", "seu normal"))}"
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        told["what the app learned"] = "${ends(under("Frequência de repouso usual"))} and ${ends(under("VFC noturna usual"))}"
        assertEquals(told.mapValues { "49–55 and 43–60" }, told.toMap())
        go(Tab.TRENDS)
        assertSees("Seu normal das últimas 6 semanas é 43–60 ms")
        go(Route.SportZones)
        tap("Todos os esportes")
        tap("Reserva")
        assertSees("52 bpm")
    }

    @Test
    fun `a recovery score made of few nights says that it is less certain`() {
        backFromAnIllness(marked = true)
        open()
        tap("Recuperação")
        assertSees("Seu normal vem de só 12 noites com VFC. A pontuação fica mais certa a partir de 14.")
    }

    @Test
    fun `and one made of enough nights doesn't`() {
        backFromAnIllness(marked = false)
        open()
        tap("Recuperação")
        said("VFC ", "seu normal")
        assertGone("Seu normal vem de só")
    }

    @Test
    fun `the discoveries tell how many weeks their ranges are made of`() {
        for (back in 0L..8) night(back, "23:00" to "06:00")
        open()
        go(Route.Discoveries)
        explain("Sua última noite foi normal para você")
        assertSees("contra as suas 6 semanas anteriores")
    }

    @Test
    fun `marking the nights of an illness moves the usual variability on the open history`() {
        backFromAnIllness(marked = false)
        open()
        go(Tab.TRENDS)
        assertSees("é 18–87 ms")
        markTheIllness()
        assertSees("é 43–60 ms")
    }

    /** Four weeks, 23:00 to 06:30 before a work day and 00:30 to 09:00 before a free one, but for the nights [away]: those are all [hours]. */
    private fun fourWeeks(away: LongRange, hours: Pair<String, String>) {
        for (back in 0L..27) {
            val free = today.minusDays(back).dayOfWeek in WorkWeekStore.WEEKEND
            night(back, if (back in away) hours else if (free) "00:30" to "09:00" else "23:00" to "06:30")
        }
    }

    @Test
    fun `marking the nights of a holiday brings the sleep need and the social jet lag back on the open page`() {
        fourWeeks(away = 1L..14, "02:00" to "11:00")
        open()
        go(Route.Sleep())
        assertEquals("Sua necessidade: cerca de 8h 45m por dia", said("Sua necessidade"))
        assertGone("23:00 a 06:30")
        for (back in 1L..14) mark(back, SleepDiaryStore.Factor.ATYPICAL)
        assertSees("Sua necessidade: cerca de 7h 30m por dia")
        assertSees("23:00 a 06:30")
        assertSees("00:30 a 09:00")
    }

    @Test
    fun `without the marked nights there can be too few of them, and the page tells how many there are`() {
        fourWeeks(away = 1L..21, "02:00" to "11:00")
        for (back in 1L..21) mark(back, SleepDiaryStore.Factor.ATYPICAL)
        open()
        go(Route.Sleep())
        assertSees("Sua necessidade aparece com mais 7 noites.")
        assertEquals(
            "Precisa de 5 noites de trabalho e 4 de dias livres em quatro semanas, sem as que você marcou como atípicas. Você tem 5 e 2.",
            said("em quatro semanas"),
        )
    }

    @Test
    fun `what was missed on the marked nights is still missed`() {
        for (back in 0L..27) night(back, if (back in 4L..10) "02:00" to "06:00" else "23:00" to "06:30")
        for (back in 4L..10) mark(back)
        open()
        go(Route.Sleep())
        assertSees("Sua necessidade: cerca de 7h 30m por dia")
        assertSees("24h 30m")
        assertSees("em atraso nos últimos 14 dias, cerca de 1h 45m por dia")
    }

    @Test
    fun `and on the open page of what the app learned`() {
        backFromAnIllness(marked = false)
        open()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertEquals("41 bpm a 72 bpm, a partir de 19 dias", under("Frequência de repouso usual"))
        markTheIllness()
        assertSees("49 bpm a 55 bpm, a partir de 12 dias")
    }

    @Test
    fun `and the effort to aim for, which goes by the recovery`() {
        backFromAnIllness(marked = false)
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        for (back in 1L..15) store.putMinutes(offset, List(80) { MinuteSample(at("08:00", back) + it * 600L, heartRate = 90) })
        open()
        fun level() = page.cachedEffort(today)?.target?.level
        assertTrue("${page.cachedEffort(today)}", await { level() == Readiness.Level.READY })
        markTheIllness()
        assertTrue("${page.cachedEffort(today)}", await { level() == Readiness.Level.STEADY })
    }

    /** Whether the clock is in the middle of the user's night at each of [times] of [date]. */
    private fun middleOfTheNight(date: LocalDate, vararg times: String) =
        times.map { store.inTheMiddleOfTheNight(app, date.atTime(LocalTime.parse(it)).atZone(ZoneId.systemDefault())) }

    /** A Saturday with no holiday near, so what is a work day doesn't go by when the tests run. */
    private val saturday = LocalDate.of(2026, 3, 14)

    private fun nightUntil(date: LocalDate, hours: Pair<String, String>) = night(ChronoUnit.DAYS.between(date, today), hours)

    @Test
    fun `the middle of the night goes by the hours of the last two weeks`() {
        for (back in 1L..5) night(back, "00:30" to "08:00")
        for (back in 15L..21) night(back, "21:00" to "04:00")
        assertEquals(listOf(false, true, true, false), middleOfTheNight(today, "00:29", "00:30", "06:59", "07:00"))
    }

    @Test
    fun `until the nights are known it goes from eleven to five`() {
        for (back in 1L..2) night(back, "03:00" to "11:00")
        assertEquals(listOf(false, true, true, false), middleOfTheNight(today, "22:59", "23:00", "04:59", "05:00"))
    }

    @Test
    fun `a night slept in three stretches goes from the first to the last`() {
        for (back in 1L..5) night(back, "23:00" to "00:30", "01:00" to "05:00", "05:30" to "07:00")
        assertEquals(listOf(true, true, false), middleOfTheNight(today, "23:00", "05:59", "06:00"))
    }

    @Test
    fun `its middle comes later on the days one sleeps in`() {
        for (day in 1L..14) saturday.minusDays(day).let { nightUntil(it, if (it.dayOfWeek in WorkWeekStore.WEEKEND) "01:00" to "10:00" else "23:00" to "06:30") }
        val friday = saturday.minusDays(1)
        assertEquals("before a work day", listOf(true), middleOfTheNight(friday.minusDays(1), "23:30"))
        assertEquals("Friday", listOf(false, false), middleOfTheNight(friday, "08:00", "23:30"))
        assertEquals("Saturday", listOf(true, true, false), middleOfTheNight(saturday, "01:00", "08:00", "09:00"))
        DaysOffStore.save(app, DaysOffStore.Own("holiday", "", MarkedDays(friday, friday, works = false, everyYear = false)))
        assertEquals("Friday off", listOf(true), middleOfTheNight(friday, "08:00"))
    }

    @Test
    fun `the nights of a trip don't move it`() {
        for (day in 1L..5) nightUntil(saturday.minusDays(day), "22:00" to "07:00")
        for (day in 6L..12) nightUntil(saturday.minusDays(day), "02:00" to "06:00")
        assertEquals("not told of the trip", listOf(false), middleOfTheNight(saturday, "05:30"))
        LifeModeStore.save(app, LifeModes.Period("trip", LifeMode.TRAVEL, saturday.toEpochDay() - 12, saturday.toEpochDay() - 6))
        assertEquals("told, and with no other day off to go by", listOf(true), middleOfTheNight(saturday, "05:30"))
    }

    /** A day of [steps] by the band's own count, of which the minutes on the phone hold [stored]. */
    private fun walked(back: Long, stored: Int = 8_000, steps: Int = 8_000) {
        val zone = ZoneId.systemDefault()
        val day = today.minusDays(back)
        val offset = zone.rules.getOffset(Instant.now()).totalSeconds
        val from = day.atTime(17, 0).atZone(zone).toEpochSecond()
        store.putMinutes(offset, List(stored / 100) { MinuteSample(from + it * 60L, steps = 100) })
        store.putSummary(DailySummary(day.atTime(23, 59).atZone(zone).toEpochSecond(), offset, steps = steps.toLong()), System.currentTimeMillis())
    }

    @Test
    fun `days the phone has only part of don't make an ordinary day look like a long one`() {
        walked(1)
        for (back in 8L..18) walked(back)
        // The band keeps a few days of minutes, but its count of the whole day comes all the same.
        for (back in 19L..40) walked(back, stored = 2_000)
        open()
        tap("Dia anterior")
        assertSees("8.000 passos")
        assertEquals("Você andou como de costume", said("Você andou"))
        assertEquals("Em metade dos seus dias você dá de 8.000 a 8.000 passos", said("metade dos seus dias"))
    }

    @Test
    fun `marking the days of an illness brings the usual steps back, on the open page`() {
        for (back in listOf(1L) + (19L..30)) walked(back)
        for (back in 8L..18) walked(back, stored = 1_000, steps = 1_000)
        open()
        tap("Dia anterior")
        assertSees("de 1.000 a 8.000 passos")
        for (back in 8L..18) mark(back, SleepDiaryStore.Factor.ILLNESS)
        assertSees("de 8.000 a 8.000 passos")
    }

    @Test
    fun `and marking those of a fever brings the ribbons back to their colours`() {
        val zone = ZoneId.systemDefault()
        val now = Instant.now().epochSecond
        for (back in 0L..26) {
            val fever = if (back in 8..21) 20 else 0
            store.putMinutes(zone.rules.getOffset(Instant.now()).totalSeconds, (0..143).map { at("00:00", back) + it * 600L }.filter { it < now }.map { MinuteSample(it, heartRate = 65 + fever + (it / 600 % 5).toInt()) })
            night(back, "23:00" to "06:00")
        }
        val night = store.sleeps(now - 86_400, now).byDay(zone).last()
        open()
        /** What today and last night are coloured like, and yesterday among the other days. */
        fun colours() = listOf(page.cached(today)?.ribbon, runBlocking { NightStoryViewModel(app).load(night, 0) }.ribbon).map { day -> day?.slots?.mapNotNull { it.pulse }?.average() }
        go(Route.RibbonField)
        val field = "Uma fita por dia, lado a lado"
        assertTrue(touched(field, 0.95f).orEmpty().endsWith("· 24 h bem abaixo do seu normal"))
        assertEquals(listOf(-1.0, -1.0), colours())
        for (back in 8L..21) mark(back, SleepDiaryStore.Factor.ILLNESS)
        fun yesterday() = chart(field).config.getOrNull(SemanticsProperties.StateDescription).orEmpty().replace('\u00a0', ' ')
        assertTrue(yesterday(), await { yesterday().endsWith("· 24 h lidas, dentro do seu normal") })
        assertTrue("${colours()}", await { colours().all { it != null && it in -0.1..0.1 } })
    }

    @Test
    fun `nor today look like one before it is over`() {
        clockReads(20)
        walked(0)
        for (back in 8L..18) walked(back)
        for (back in 19L..40) walked(back, stored = 2_000)
        open()
        assertSees("8.000 passos")
        assertEquals("Em metade dos seus dias você dá de 8.000 a 8.000 passos até esta hora", said("metade dos seus dias"))
    }
}
