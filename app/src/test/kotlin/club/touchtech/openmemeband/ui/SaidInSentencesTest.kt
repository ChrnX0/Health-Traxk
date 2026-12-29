package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A day, a value or a count inside a sentence reads as a person would say it. */
class SaidInSentencesTest : RealUse() {
    private val store get() = app.features.health.store
    private val today = LocalDate.now()

    private fun at(hour: Int, back: Long) = today.minusDays(back).atTime(hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun said(text: String) = assertTrue("nothing says '$text': ${texts().distinct().take(80)}", await { parts().any { SemanticsActions.GetTextLayoutResult in it.config && words(it) == text } })

    @Test
    fun `yesterday has a small letter where it isn't the first word`() {
        atHour(14)
        use()
        assertTrue("never synced", await { app.features.health.syncer.status.value.lastSyncMillis != null })
        band.carryAway(noticedAfterMs = 500)
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
        asleep(hours = 25)
        assertSees("Última sincronização: ontem, às 13:")
        go(Tab.WORKOUTS)
        said("Última sincronização: ontem")
    }

    @Test
    fun `the day that zones of one's own were saved has a small letter too`() {
        SportZonesStore.add(app, SportZones.Version(SportZones.ALL_SPORTS, 0, at(9, 1) * 1000, SportZones.Method.CUSTOM, listOf(90, 110, 130, 150, 170)))
        val start = System.currentTimeMillis() / 1000 - 3_600
        store.putSets(start, 30, 30)
        open(height = 6000)
        go(Route.Workout(start))
        said("Pelas suas zonas, salvas: ontem")
    }

    /** "Maior valor em segunda-feira" didn't say the value, and nobody says it so. */
    @Test
    fun `the lowest and the highest value of the week come with their day`() {
        for (back in 3L downTo 0) store.putSummary(DailySummary(at(0, back), -10_800, restingHr = 52 + back.toInt(), avgStress = 40 - back.toInt()), at(20, back))
        open(height = 6000)
        go(Tab.TRENDS)
        val day = DateTimeFormatter.ofPattern("EEE d", Locale.forLanguageTag("pt-BR")).format(today)
        said("Menor valor: 52 · $day")
        said("Maior valor: 40 · $day")
    }

    @Test
    fun `sets are counted as a person counts them`() {
        fun session(back: Long, sets: Int) = StrengthLogStore.change(app, at(9, back)) {
            StrengthLog.Session("s$back", at(9, back), listOf(StrengthLog.Exercise("Supino", List(sets) { n -> StrengthLog.Entry(8, 40.0, at(9, back) + n * 60) })))
        }
        session(back = 1, sets = 1)
        session(back = 2, sets = 12)
        open(height = 3000)
        go(Route.StrengthLog)
        assertSees("1 série · 320 kg no total Supino")
        assertSees("12 séries · 3.840 kg no total Supino")
    }

    @Test
    fun `days with a symptom and days without it are counted in words`() {
        for (back in 1L..12L) store.putSummary(DailySummary(at(0, back), -10_800, restingHr = if (back <= 3) 60 else 55), at(20, back))
        for (back in 1L..3L) WellbeingStore.save(app, Wellbeing.Symptom("s$back", "Dor de cabeça", at(15, back), 3, null))
        open(height = 5000)
        go(Route.Symptoms)
        said("Com ele: 60 bpm (3 dias) · sem: 55 bpm (9 dias)")
    }

    @Test
    fun `the lines of the report on problems are counted in words`() {
        open(height = 5000)
        go(Route.SettingsSub(SettingsPage.DIAGNOSTICS))
        assertUnder("Registro do app", " linhas")
        assertGone("Linhas:")
    }

    @Test
    fun `the next period of the cycle can't be taken for the next week`() {
        app.features.cycle.setEnabled(true)
        app.features.cycle.periodStarted(today.minusDays(2))
        open(height = 5000)
        go(Route.Cycle)
        assertSees("Próxima menstruação")
        assertGone("Próximo período")
    }

    /** "Versão" and under it "Versão 1". */
    @Test
    fun `the version of an app on the band says once what it is`() {
        band.apps += SimulatedBand.QuickApp(MapsNavigation.NAV_APP, "Navegação")
        use()
        go(Route.Navigation)
        assertSees("Versão")
        assertEquals("1", under("Versão"))
    }

    @Test
    fun `the backup's row is short, and what stays out of it is said under the group`() {
        open(height = 7000)
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        assertSees("Um ZIP com os dados de saúde, os códigos QR, as fotos do seu mostrador e quase todas as configurações")
        assertEquals("the note is in the row", 1, parts().count { "O ZIP está sem senha" in words(it) && SemanticsActions.GetTextLayoutResult in it.config && !words(it).startsWith("Um ZIP") })
    }
}
