package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A dash is drawn where a figure is missing. A screen reader has no word for it: each page has to say that there is nothing. */
class MissingFigureTest : InTheMorning() {
    private val today get() = LocalDate.now()

    private fun dashes(page: Any): List<String> = scraps().filter { "no word for a dash" in it }.map { "$page $it" }

    private fun dashesOf(pages: List<Route>): List<String> = pages.flatMap { page ->
        go(page)
        dashes(page).also { back() }
    }

    private fun metrics(day: LocalDate = today) = Metric.entries.flatMap { metric -> Period.entries.map { Route.MetricDetail(metric, day, it) } } +
        Period.entries.map { Route.Sleep(day, it) } + Route.LightMovement(day) + Route.ActiveMinutes(day)

    /** What the band told of the day [back] days ago is [summary] alone. */
    private fun only(back: Long, summary: (Long, Int) -> DailySummary) =
        store.putSummary(summary(at("00:00", back), ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds), Instant.now().epochSecond)

    private fun dashesAtHome(): List<String> = listOf(false to false, false to true, true to false).flatMap { (classic, list) ->
        app.features.update { it.copy(todayClassic = classic, todayList = list) }
        settle(1500)
        dashes("Hoje, classic $classic, list $list")
    }

    @Test
    fun `an app with nothing in it yet has words for that`() {
        open()
        val found = dashesAtHome() + (Tab.entries - Tab.TODAY).flatMap { tab ->
            go(tab)
            dashes(tab)
        } + dashesOf(metrics() + HealthArea.entries.map(Route::HealthArea) + listOf(Route.WeatherMusic, Route.Records, Route.TrainingWeeks(), Route.Vo2Max, Route.StrengthLog, Route.HomeTests, Route.BalanceTest, Route.WalkTest, Route.BalanceTry, Route.WalkRun, Route.ChairTest, Route.ChairTry, Route.StandTest, Route.StandRun))
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `a day of which one number is known has words for the others`() {
        only(0) { at, tz -> DailySummary(at, tz, steps = 4_000) }
        only(1) { at, tz -> DailySummary(at, tz, avgHr = 70) }
        only(2) { at, tz -> DailySummary(at, tz, restingHr = 55) }
        only(3) { at, tz -> DailySummary(at, tz, minHr = 50, maxHr = 120) }
        only(4) { at, tz -> DailySummary(at, tz, maxStress = 60) }
        only(5) { at, tz -> DailySummary(at, tz, avgSpo2 = 96) }
        only(6) { at, tz -> DailySummary(at, tz, minSpo2 = 91) }
        store.notifyChanged()
        open()
        val found = dashesAtHome() + listOf(Tab.TRENDS, Tab.HEALTH).flatMap { tab -> go(tab).let { dashes(tab) } } + dashesOf(HealthArea.entries.map(Route::HealthArea)) + (0L..6).flatMap { dashesOf(metrics(today.minusDays(it))) }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `it is told once, and not beside words that say the same`() {
        only(0) { at, tz -> DailySummary(at, tz, steps = 4_000) }
        store.notifyChanged()
        open()
        app.features.update { it.copy(todayClassic = true) }
        assertTrue("${heard()}", await { heard().any { it.startsWith("Frequência cardíaca, ") } })
        assertEquals("Frequência cardíaca, Sem leituras", heard().single { it.startsWith("Frequência cardíaca, ") })
    }

    /** A white bar as large as a temperature stood in it, between "Não definido" and the words that say why. */
    @Test
    fun `without a forecast the big card of the weather says why, and nothing else`() {
        open()
        go(Route.WeatherMusic)
        assertSees("Clima desativado")
        assertEquals(listOf("Clima e música", "Clima desativado"), written().takeWhile { it != "Clima na pulseira" })
    }
}
