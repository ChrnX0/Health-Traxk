package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SimulatedBand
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
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.usualWakingUp
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import club.touchtech.openmemeband.ui.trends.NightStoryViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    /** A week of four hours a night away from home, and [home] of the user's own nights since: 23:00 to 06:00. No day is off, on whatever date this runs. */
    private fun backFromATrip(home: Long) {
        daysOff()
        for (back in 0L until home) night(back, "23:00" to "06:00")
        for (back in home until home + 7) night(back, "02:00" to "06:00")
    }

    private fun onTheBand() = app.features.traxk.night(Instant.now().epochSecond).second.optInt("u")

    /** The morning's notices are posted. */
    private fun tellTheMorning() {
        for (notice in listOf("morning_notification", "sleep_briefing")) app.getSharedPreferences(notice, Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        MorningNotification.maybeNotifyLatestNight(app, store)
        SleepBriefing.deliver(app)
    }

    /** What the app learned under [title], a line for each kind of day. */
    private fun learned(title: String): String {
        under(title)
        return written().dropWhile { it != title }.drop(1).takeWhile { "a partir de" in it }.joinToString("\n")
    }

    /** How long the user usually sleeps and from when, as each place tells it. */
    private fun everywhere(): String {
        tellTheMorning()
        val away = listOf(told(41081).substringBefore(" The band"), told(17).lines().last(), "${onTheBand()} minutes on the band")
        open()
        val day = said("Seu normal: ")
        tap("Ver medições e referências")
        val hoje = listOf(day, said("nas 6 semanas anteriores"), said("Hora de dormir "))
        tap("Alça do painel")
        go(Route.Discoveries)
        val discoveries = said("Sono: ", "No seu normal")
        go(Route.Sleep())
        tap("Comparar com outras noites")
        val sleep = listOf(discoveries, said("nas 6 semanas anteriores"), said("Seu sono costuma começar"))
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        return (away + hoje + sleep + learned("Tempo de sono normal") + learned("Horário normal de dormir")).joinToString("\n")
    }

    private val ownNights = """
        You slept 7h 00m, within your usual (6h 40m to 7h 20m). Sleep started near your usual bedtime.
        Your usual: 6h 40m to 7h 20m (8 nights).
        420 minutes on the band
        Seu normal: 6h 40m a 7h 20m
        Seu normal: 6h 40m a 7h 20m · 8 noites nas 6 semanas anteriores
        Hora de dormir 23:00
        Sono: 7h 00m. No seu normal: 6h 40m a 7h 20m
        Seu normal: 6h 40m a 7h 20m · 8 noites nas 6 semanas anteriores
        Seu sono costuma começar às 23:00 · 8 noites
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
        assertTrue(await { page.cached(today) != null })
        assertGone("Hora de dormir")
        for (back in 6L..12) mark(back)
        assertSees("Hora de dormir 23:00")
    }

    @Test
    fun `the diary tells that a trip turned on makes the night an unusual one by itself`() {
        backFromATrip(home = 6)
        LifeModeStore.save(app, LifeModes.Period("trip", LifeMode.TRAVEL, today.toEpochDay() - 12, today.toEpochDay() - 6))
        open()
        go(Route.Sleep(today.minusDays(6)))
        tap("Adicionar detalhes")
        assertSees("Este dia está marcado como “Viagem”")
        go(Route.Sleep(today.minusDays(5)))
        tap("Adicionar detalhes")
        assertSees("Marcar esta noite como atípica")
        assertGone("Este dia está marcado como")
    }

    @Test
    fun `days without the band don't change what was usual before the last night`() {
        daysOff()
        for (back in 5L..11) night(back, "23:00" to "06:00")
        for (back in 12L..18) night(back, "01:00" to "06:00")
        assertEquals("on the band", 5 * 60 + 53, onTheBand())
        open()
        go(Route.Sleep(today.minusDays(5)))
        tap("Comparar com outras noites")
        assertEquals("Seu normal: 3h 32m a 8h 14m · 13 noites nas 6 semanas anteriores", said("nas 6 semanas anteriores"))
        assertEquals("Seu sono costuma começar às 01:00 · 13 noites", said("Seu sono costuma começar"))
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertEquals("3h 32m a 8h 14m, a partir de 13 dias", under("Tempo de sono normal"))
        assertEquals("01:00, a partir de 13 dias", under("Horário normal de dormir"))
    }

    @Test
    fun `in the evening Hoje tells the usual sleep that the other pages have`() {
        clockReads(22)
        daysOff()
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
        daysOff()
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
        told["the recovery score"] = "${ends(said("Frequência em repouso ", "seu normal"))} and ${ends(said("VFC noturna ", "seu normal"))}"
        go(Route.Discoveries)
        told["the discoveries"] = "${ends(said("Frequência em repouso: ", "seu normal"))} and ${ends(said("VFC noturna: ", "seu normal"))}"
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        told["what the app learned"] = "${ends(under("Frequência em repouso normal"))} and ${ends(under("VFC noturna normal"))}"
        assertEquals(told.mapValues { "49–55 and 43–60" }, told.toMap())
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertEquals("the page of the pulse", "49–55", ends(said("Frequência em repouso: ", "seu normal")))
        go(Tab.TRENDS)
        assertSees("Seu normal das últimas 6 semanas vai de 43 a 60 ms")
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
        said("VFC noturna ", "seu normal")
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
        assertSees("vai de 18 a 87 ms")
        markTheIllness()
        assertSees("vai de 43 a 60 ms")
    }

    /** Four weeks, 23:00 to 06:30 before a work day and 00:30 to 09:00 before a free one, but for the nights [away]: those are all [hours]. */
    private fun fourWeeks(away: LongRange, hours: Pair<String, String>) {
        noHolidays()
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
        assertEquals("41 a 72 bpm, a partir de 19 dias", under("Frequência em repouso normal"))
        markTheIllness()
        assertSees("49 a 55 bpm, a partir de 12 dias")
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

    /** When the user mostly gets up, as told at nine in the morning of today. */
    private fun gettingUp() = store.usualWakingUp(app, today.atTime(9, 0).atZone(ZoneId.systemDefault()))?.let { LocalTime.of(it / 60, it % 60).toString() }

    @Test
    fun `when one mostly gets up goes by the last two weeks, the last night among them`() {
        for (back in 14L..20) night(back, "21:00" to "04:00")
        night(1, "23:00" to "06:40")
        night(13, "23:00" to "06:10")
        assertNull("two nights don't say it", gettingUp())
        night(0, "23:00" to "07:30")
        assertEquals("06:40", gettingUp())
    }

    @Test
    fun `it is one hour for all the days, and that of the days off is the odd one`() {
        daysOff(0, 1)
        for (back in 0L..13) night(back, if (back % 7 < 2) "01:00" to "10:00" else "23:00" to "06:30")
        assertEquals("06:30", gettingUp())
    }

    @Test
    fun `one gets up when the last stretch of the night is over, and not from a nap nor on a trip`() {
        for (back in 0L..2) night(back, "22:00" to "03:00", "03:40" to "06:40")
        for (back in 3L..7) night(back, "03:00" to "11:00").also { mark(back) }
        for (back in 8L..12) at("14:00", back - 1).let { store.putSleep(HealthStore.Sleep(it, it + 4_200, 0, null, null, null, null, null, null, null, nap = true), emptyList(), "nap$it") }
        assertEquals("06:40", gettingUp())
    }

    /** A day of [steps] by the band's own count, of which the minutes on the phone hold [stored]. */
    private fun walked(back: Long, stored: Int = 8_000, steps: Int = 8_000) {
        val zone = ZoneId.systemDefault()
        val day = today.minusDays(back)
        val offset = zone.rules.getOffset(Instant.now()).totalSeconds
        val from = day.atTime(17, 0).atZone(zone).toEpochSecond()
        store.putMinutes(offset, List(stored / 100) { MinuteSample(from + it * 60L, steps = 100) })
        store.putSummary(DailySummary(day.atStartOfDay(zone).toEpochSecond(), offset, steps = steps.toLong()), System.currentTimeMillis())
    }

    /** A day with the band on from eight to eight, standing by its own marks in the first [hours] of them. */
    private fun stood(back: Long, hours: Int) {
        val midnight = today.minusDays(back).atStartOfDay(ZoneId.systemDefault())
        val at = midnight.toEpochSecond()
        store.putMinutes(midnight.offset.totalSeconds, List(24) { MinuteSample(at + (16 + it) * 1800L, heartRate = 70, steps = 0) })
        store.putSummary(DailySummary(at, midnight.offset.totalSeconds, standingMask = ((1 shl hours) - 1) shl 8), System.currentTimeMillis())
    }

    /** The only days unlike the others of their weekday. */
    private fun only(days: ClosedRange<LocalDate>, works: Boolean) =
        DaysOffStore.save(app, DaysOffStore.Own("only", "", MarkedDays(days.start, days.endInclusive, works, everyYear = false)))

    private fun only(day: LocalDate, works: Boolean) = only(day..day, works)

    /** Six weeks and a day, but for the last [but] nights: in bed from 23:00 to 08:00 before a day off, and from 22:00 to 05:00 before one of work. */
    private fun sixWeeks(but: Long = 0) {
        val calendar = DaysOffStore.calendar(app)
        for (back in but..42) night(back, if (calendar.works(today.minusDays(back))) "22:00" to "05:00" else "23:00" to "08:00")
    }

    @Test
    fun `the sleep before a day off is held against that before the others, wherever it is said`() {
        daysOff(0, 1)
        sixWeeks()
        val told = """
            You slept 9h 00m, within your usual (8h 41m to 9h 19m on days off). Sleep started near your usual bedtime.
            Your usual: 8h 41m to 9h 19m on days off (12 nights).
            540 minutes on the band
            Seu normal: 8h 41m a 9h 19m nas folgas
            Seu normal: 8h 41m a 9h 19m nas folgas · 12 noites nas 6 semanas anteriores
            Hora de dormir 22:00
            Sono: 9h 00m. No seu normal: 8h 41m a 9h 19m nas folgas
            Seu normal: 8h 41m a 9h 19m nas folgas · 12 noites nas 6 semanas anteriores
            Seu sono costuma começar às 23:00 antes de folgas · 4 noites
            6h 43m a 7h 17m em dias de trabalho, a partir de 30 dias
            8h 41m a 9h 19m nas folgas, a partir de 12 dias
            22:00 antes de dias de trabalho, a partir de 10 dias
            23:00 antes de folgas, a partir de 4 dias
        """.trimIndent()
        assertEquals(told, everywhere())
    }

    @Test
    fun `choosing the days off moves the usual sleep and bedtime on the open pages`() {
        daysOff(0, 1)
        sixWeeks()
        open()
        /** On the page that [show] opens, [before] with two days off a week and [after] with none. */
        fun moves(before: String, after: String, show: () -> Unit) {
            daysOff(0, 1)
            show()
            assertSees(before)
            daysOff()
            assertSees(after)
        }
        moves("Seu normal: 8h 41m a 9h 19m nas folgas", "Seu normal: 5h 25m a 9h 12m") { go(Tab.TODAY) }
        moves("O tempo de sono é comparado só com o das noites antes do mesmo tipo de dia", "Seu normal: 5h 25m a 9h 12m · 42 noites") {
            go(Tab.TODAY)
            tap("Ver medições e referências")
        }
        assertGone("O tempo de sono é comparado só com")
        tap("Alça do painel")
        moves("Seu normal: 8h 41m a 9h 19m nas folgas", "Seu normal: 5h 25m a 9h 12m") { go(Route.Sleep()) }
        moves("No seu normal: 8h 41m a 9h 19m nas folgas", "No seu normal: 5h 25m a 9h 12m") { go(Route.Discoveries) }
        moves("8h 41m a 9h 19m nas folgas · 12 noites", "5h 25m a 9h 12m · 42 noites") {
            go(Route.Sleep())
            tap("Comparar com outras noites")
        }
        moves("Seu sono costuma começar às 23:00 antes de folgas · 4 noites", "Seu sono costuma começar às 22:00 · 14 noites") {}
        val learned = { go(Route.SettingsSub(SettingsPage.GUIDANCE)) }
        moves("8h 41m a 9h 19m nas folgas, a partir de 12 dias", "5h 25m a 9h 12m, a partir de 42 dias", learned)
        moves("23:00 antes de folgas, a partir de 4 dias", "22:00, a partir de 14 dias", learned)
    }

    @Test
    fun `the Sleep page tells the hours of the nights before work and before the days off`() {
        daysOff(0, 1)
        sixWeeks()
        open()
        go(Route.Sleep())
        tap("Comparar com outras noites")
        assertSees("Dias de trabalho (10 noites): dormir 22:00 · meio da noite 01:30 · acordar 05:00")
        assertSees("Dias livres (4 noites): dormir 23:00 · meio da noite 03:30 · acordar 08:00")
        tap("Ver os números")
        assertSees("Dormiu às 23:00 · horário normal 23:00 antes de folgas · comparado com 4 noites")
        // A day of work among them says as much as another of its kind.
        only(today.minusDays(7), works = true)
        assertSees("Dias de trabalho (11 noites)")
        assertSees("horário normal 23:00 antes de folgas · comparado com 3 noites")
        // With two left there are too few of them to tell their hours apart.
        only(today.minusDays(8)..today.minusDays(7), works = true)
        assertSees("horário normal 22:00 · comparado com 14 noites")
        assertGone("Dias livres (")
    }

    @Test
    fun `touched, a night the usual range is not made of says so`() {
        daysOff(0, 1)
        sixWeeks()
        mark(7)
        open()
        go(Route.Discoveries)
        /** What the chart of the time asleep says of the night [back], without its date. */
        fun night(back: Long) = touched(chartNamed("Sono: ", "seu normal"), (41.5f - back) / 42)?.substringAfter(" · ")
        assertEquals(listOf("9h 00m", "9h 00m", "7h 00m · não conta", "9h 00m · não conta", "9h 00m"), listOf(0L, 1L, 2L, 7L, 8L).map(::night))
        explain("Sua última noite foi normal para você")
        assertSees("O tempo de sono é comparado só com o das noites antes do mesmo tipo de dia, de trabalho ou de folga.")
        assertSees("Os pontos vazados são noites que não contam para a faixa.")
        daysOff()
        assertGone("O tempo de sono é comparado só com")
        assertEquals(listOf("7h 00m", "9h 00m · não conta"), listOf(2L, 7L).map(::night))
    }

    @Test
    fun `in the evening Hoje tells how long the sleep before the coming day usually is`() {
        clockReads(22)
        // Tomorrow and the day after it.
        daysOff(6, 5)
        sixWeeks()
        open()
        assertEquals("Você costuma dormir 9h 00m nas folgas", said("Você costuma dormir", "h "))
        assertEquals("23:00", under("Antes de uma folga você costuma dormir perto das"))
        assertSees("Hora de dormir 23:00")
        only(today.plusDays(1), works = true)
        assertSees("Você costuma dormir 7h 00m em dias de trabalho")
        assertEquals("22:00", under("Antes de um dia de trabalho você costuma dormir perto das"))
        assertGone("Hora de dormir")
        go(Route.Sleep())
        tap("Comparar com outras noites")
        assertEquals("Seu normal: 6h 43m a 7h 17m em dias de trabalho · 30 noites nas 6 semanas anteriores", said("nas 6 semanas anteriores"))
    }

    @Test
    fun `in the morning of a day of work the bedtime on the ribbon is the one before the day off that comes`() {
        // Tomorrow and the day after it.
        daysOff(6, 5)
        sixWeeks()
        open()
        assertSees("Hora de dormir 23:00")
    }

    @Test
    fun `past midnight the usual bedtime is still the one before today`() {
        clockReads(1)
        daysOff(0, 1)
        sixWeeks(but = 1)
        open()
        assertEquals("23:00", under("Antes de uma folga você costuma dormir perto das"))
    }

    @Test
    fun `moving the alarm tells the sleep until it, in bed as before other days like the one it rings on`() {
        clockReads(20)
        // Tomorrow and the day after it.
        daysOff(6, 5)
        sixWeeks()
        val band = SimulatedBand(app)
        open()
        band.connect()
        tap(app.getString(R.string.line_open_day))
        fun earlier() = nodes().firstNotNullOfOrNull { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label.replace('\u00a0', ' ') == "15 minutos mais cedo" } }
        assertTrue("no alarm to move: ${texts()}", await { earlier() != null })
        earlier()!!.action()
        assertSees("de 06:30 para 06:15? 7h 15m de cama, 1h 45m a menos do que costuma dormir nas folgas.")
        only(today.plusDays(1), works = true)
        assertSees("de 06:30 para 06:15? 8h 15m de cama, 1h 15m a mais do que costuma dormir em dias de trabalho.")
    }

    @Test
    fun `nights as long as those before work are told as short on days off`() {
        daysOff(0, 1, 2)
        sixWeeks(but = 3)
        for (back in 0L..2) night(back, "23:00" to "06:00")
        // The band has gone on counting since: the night is over.
        store.putMinutes(0, List(60) { MinuteSample(at("07:30") + it * 60L, heartRate = 60) })
        PersonalAlertNotifier.change(app) { PersonalAlertNotifier.Choices(setOf(PersonalAlerts.Kind.SHORT_SLEEP), days = 3) }
        PersonalAlertNotifier.check(app, store)
        assertTrue("told: ${told(41340)}", "for 3 nights" in told(41340))
    }

    @Test
    fun `a day off in the middle of the week is a free one for the social jet lag too`() {
        daysOff(1)
        for (back in 0L..13) night(back, "23:00" to "06:00")
        open()
        go(Route.Sleep())
        val told = "Precisa de 5 noites de trabalho e 4 de dias livres em quatro semanas, sem as que você marcou como atípicas. Você tem"
        assertEquals("$told 12 e 2.", said("em quatro semanas"))
        only(today.minusDays(3), works = false)
        assertSees("$told 11 e 3.")
    }

    @Test
    fun `a day off in the middle of the week is one of those with longer sleep, for the sleep need too`() {
        daysOff(1)
        for (back in 0L..34) night(back, "23:00" to if (back % 7 == 1L || back == 3L) "08:00" else "06:00")
        open()
        go(Route.Sleep())
        assertSees("Sua necessidade: cerca de 7h 00m por dia")
        assertGone("Nos dias livres você dorme")
        only(today.minusDays(3), works = false)
        assertSees("Nos dias livres você dorme 2h 00m a mais")
    }

    @Test
    fun `a day off is held against the other days off, on the open page too`() {
        daysOff(1, 2)
        for (back in 1L..41) (if (back % 7 in 1..2) 5_000 else 9_000).let { walked(back, it, it) }
        open()
        tap("Dia anterior")
        assertEquals("Em metade dos seus dias de folga você dá de 5.000 a 5.000 passos", said("metade dos seus dias"))
        assertEquals("Você andou como de costume", said("Você andou"))
        only(today.minusDays(1), works = true)
        assertSees("Em metade dos seus dias de trabalho você dá de 9.000 a 9.000 passos")
        assertEquals("Você andou menos que de costume", said("Você andou"))
        daysOff()
        assertSees("Em metade dos seus dias você dá de")
    }

    @Test
    fun `the hours standing on a day off are held against those of the others, on the open page too`() {
        daysOff(1, 2)
        for (back in 1L..42) stood(back, if (back % 7 in 1..2) 8 else 12)
        open()
        go(Route.MetricDetail(Metric.STEPS, today.minusDays(1)))
        assertSees("Seu normal das últimas 6 semanas: 8 h nas folgas")
        explain("Horas em pé")
        assertSees("Uma folga é comparada só com as outras folgas")
        only(today.minusDays(1), works = true)
        assertSees("Seu normal das últimas 6 semanas: 12 h em dias de trabalho")
        daysOff()
        assertGone("em dias de trabalho")
        assertSees("Seu normal das últimas 6 semanas: 12 h por dia")
        assertGone("Uma folga é comparada")
    }

    @Test
    fun `the routine sets the days off against the others, whatever weekday they fall on, on the open page too`() {
        daysOff(1, 2)
        for (back in 1L..91) (if (back % 7 in 1..2) 5_000 else 9_000).let { walked(back, it, it) }
        open()
        go(Tab.TRENDS)
        tap("Trimestre")
        assertSees("Folgas em relação aos dias de trabalho")
        tap("Passos: 4.000 a menos")
        fun steps(title: String) = under(said("$title (")).lines().map { it.substringAfter(": ") }.toSet()
        assertEquals(listOf(setOf("9.000"), setOf("5.000")), listOf(steps("Dias de trabalho"), steps("Folgas")))
        daysOff()
        assertGone("Folgas em relação aos dias de trabalho")
    }

    @Test
    fun `a coffee of the days off is not held against the nights of work, whatever weekday they fall on, on the open page too`() {
        daysOff(1, 2)
        for (back in 0L..27) {
            night(back, "23:00" to "07:00")
            val coffee = if (back % 7 in 1..2) setOf(SleepDiaryStore.Factor.CAFFEINE.key) else emptySet()
            SleepDiaryStore.save(app, today.toEpochDay() - back, SleepDiaryStore.Entry(quality = 3, factors = coffee))
        }
        open()
        go(Route.Sleep())
        tap("Comparar com outras noites")
        assertSees("8 noites com · 0 noites sem")
        assertSees("Para comparar, são precisas pelo menos 5 noites com e 4 noites sem, do mesmo tipo de dia (trabalho ou folga)")
        daysOff()
        assertSees("8 noites com · 20 noites sem")
        assertGone("Para comparar, são precisas pelo menos")
    }

    @Test
    fun `days the phone has only part of don't make an ordinary day look like a long one`() {
        daysOff()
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
        daysOff()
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
        daysOff()
        clockReads(20)
        walked(0)
        for (back in 8L..18) walked(back)
        for (back in 19L..40) walked(back, stored = 2_000)
        open()
        assertSees("8.000 passos")
        assertEquals("Em metade dos seus dias você dá de 8.000 a 8.000 passos até esta hora", said("metade dos seus dias"))
    }
}
