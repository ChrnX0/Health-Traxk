package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.health.PersonalAlertNotifier
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What is usual for the user is one thing, wherever it is said: how long they sleep, when they go to bed, how much they walk. */
class UsualTest : InTheMorning() {
    private val today get() = LocalDate.now()
    private val page get() = ViewModelProvider(activity)[NewTodayViewModel::class.java]

    /** A night away from home counts as one the user marked with [factor]. */
    private fun mark(back: Long, factor: SleepDiaryStore.Factor = SleepDiaryStore.Factor.TRAVEL) =
        SleepDiaryStore.save(app, today.toEpochDay() - back, SleepDiaryStore.Entry(factors = setOf(factor.key)))

    /** A week of four hours a night away from home, and the user's own nights since: 23:00 to 06:00. */
    private fun backFromATrip() {
        for (back in 0L..5) night(back, "23:00" to "06:00")
        for (back in 6L..12) night(back, "02:00" to "06:00")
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
        val hoje = listOf(said("Mediana de"), "from ${page.cached(today)?.facts?.bedtimeMinute} on the ribbon")
        tap("Alça do painel")
        go(Route.Sleep())
        tap("Comparar com outras noites")
        val sleep = listOf(said("Referência de"), said("Início habitual do sono"))
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        return (away + hoje + sleep + under("Tempo de sono usual") + under("Horário usual de dormir")).joinToString("\n")
    }

    private val ownNights = """
        Sleep duration stayed close to your median of the last 14 days (7h 00m). Sleep started near your usual bedtime.
        Previous median: 7h 00m across 5 nights.
        420 minutes on the band
        Mediana de 7h 00m · 5 noites nos 14 dias anteriores
        from 1380 on the ribbon
        Referência de 7h 00m em 5 noites anteriores com estágios registrados.
        Início habitual do sono às 23:00 · 5 noites
        7h 00m, a partir de 5 dias
        23:00, a partir de 5 dias
    """.trimIndent()

    @Test
    fun `a trip marked in the diary changes nothing of what is usual, wherever it is said`() {
        backFromATrip()
        for (back in 6L..12) mark(back)
        assertEquals(ownNights, everywhere())
    }

    @Test
    fun `nor does one told by turning the travel mode on`() {
        backFromATrip()
        LifeModeStore.save(app, LifeModes.Period("trip", LifeMode.TRAVEL, today.toEpochDay() - 12, today.toEpochDay() - 6))
        assertEquals(ownNights, everywhere())
    }

    @Test
    fun `marking the nights of a trip moves the usual bedtime on the open page`() {
        backFromATrip()
        open()
        assertTrue(await { page.cached(today)?.facts?.bedtimeMinute == 2 * 60 })
        for (back in 6L..12) mark(back)
        assertTrue("${page.cached(today)?.facts}", await { page.cached(today)?.facts?.bedtimeMinute == 23 * 60 })
        assertSees("Hora de dormir 23:00")
    }

    @Test
    fun `the diary tells that a trip turned on makes the night an unusual one by itself`() {
        backFromATrip()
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
        assertEquals("on the band", 5 * 60, onTheBand())
        open()
        go(Route.Sleep(today.minusDays(5)))
        tap("Comparar com outras noites")
        assertEquals("Referência de 5h 00m em 13 noites anteriores com estágios registrados.", said("Referência de"))
        assertEquals("Início habitual do sono às 01:00 · 13 noites", said("Início habitual do sono"))
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertEquals("5h 00m, a partir de 13 dias", under("Tempo de sono usual"))
        assertEquals("01:00, a partir de 13 dias", under("Horário usual de dormir"))
    }

    @Test
    fun `in the evening Hoje tells the usual sleep that the other pages have`() {
        clockReads(22)
        // For two weeks now two hours shorter than before.
        for (back in 0L..14) night(back, "23:00" to "05:00")
        for (back in 15L..44) night(back, "23:00" to "07:00")
        open()
        assertEquals("Você costuma dormir 6h 00m", said("Você costuma dormir", "h "))
        go(Route.Sleep())
        tap("Comparar com outras noites")
        assertEquals("Referência de 6h 00m em 14 noites anteriores com estágios registrados.", said("Referência de"))
    }

    @Test
    fun `short nights are told though the ones of an illness were shorter still`() {
        for (back in 0L..2) night(back, "00:30" to "06:00")
        for (back in 3L..7) night(back, "23:00" to "06:00")
        for (back in 8L..16) {
            night(back, "02:00" to "06:00")
            mark(back, SleepDiaryStore.Factor.ILLNESS)
        }
        // The band has gone on counting since: the night is over.
        store.putMinutes(0, List(60) { MinuteSample(at("07:30") + it * 60L, heartRate = 60) })
        PersonalAlertNotifier.set(app, PersonalAlertNotifier.Choices(setOf(PersonalAlerts.Kind.SHORT_SLEEP), days = 3))
        PersonalAlertNotifier.check(app, store)
        assertTrue("told: ${told(41340)}", "for 3 nights" in told(41340))
    }

    /** A day of 8,000 steps by the band's own count, of which the minutes on the phone hold [stored]. */
    private fun walked(back: Long, stored: Int = 8_000) {
        val zone = ZoneId.systemDefault()
        val day = today.minusDays(back)
        val offset = zone.rules.getOffset(Instant.now()).totalSeconds
        val from = day.atTime(17, 0).atZone(zone).toEpochSecond()
        store.putMinutes(offset, List(stored / 100) { MinuteSample(from + it * 60L, steps = 100) })
        store.putSummary(DailySummary(day.atTime(23, 59).atZone(zone).toEpochSecond(), offset, steps = 8_000), System.currentTimeMillis())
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
        assertEquals("Você andou o seu normal", said("Você andou"))
        assertEquals("Seu normal: 8.000 – 8.000", said("Seu normal"))
    }

    @Test
    fun `nor today look like one before it is over`() {
        clockReads(20)
        walked(0)
        for (back in 8L..18) walked(back)
        for (back in 19L..40) walked(back, stored = 2_000)
        open()
        assertSees("8.000 passos")
        assertEquals("Seu normal até esta hora: 8.000 – 8.000", said("Seu normal"))
    }
}
