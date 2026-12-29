package club.touchtech.openmemeband.ui

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.data.SharedAccess
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.AccessGrant
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** What someone was in the middle of is still there when Android ended the app in the background meanwhile. */
class EndedByAndroidTest : LitDays() {
    /** Opened by its icon again, it is made from what was kept of it. */
    private fun end() = openAgainFrom(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName))

    @Test
    fun `daily goals being set in Controle`() {
        open()
        go(Tab.BAND)
        tap("Você e suas metas")
        tap("Metas diárias")
        tap("Mais")
        assertSees("650")
        end()
        assertSees("650")
    }

    @Test
    fun `what the band is to show being put in order`() {
        open()
        val band = SimulatedBand(app)
        band.connect()
        settle(1500)
        for ((page, says) in listOf(Route.BandLayout to "Treino", Route.BandWidgets to "Passos hoje")) {
            go(page)
            assertSees(says)
            flip(0)
            assertSees(UNSAVED)
            // The app that opens has to find the band again.
            band.disconnect()
            settle(600)
            end()
            assertSees(UNSAVED)
            band.connect()
            settle(1500)
            assertSees(UNSAVED)
            back()
        }
    }

    /** Asked for by a notice while it is on screen, a page begins again. From then on what it keeps goes under another name. */
    @Test
    fun `the period of a page that a notice had begin again`() {
        open()
        repeat(2) { openFrom(RouteRequest.intent(app, RouteRequest.HEART)) }
        assertSees("Frequência cardíaca")
        tap("Mês")
        end()
        assertTrue(find("Mês") { it.config.getOrNull(SemanticsProperties.Selected) != null }.config[SemanticsProperties.Selected])
    }

    private fun moving() = inFront().single { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config && inWindow(it) }

    private fun place() = moving().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun down(by: Float) = moving().config[SemanticsActions.ScrollBy].action?.invoke(0f, by).also { settle(300) }

    /** What it shows is read again, and until then there is too little of it to go so far down. */
    @Test
    fun `how far down a window was`() {
        aDay()
        open(height = 640)
        go(Route.Sleep(day))
        val ask = "Perguntar sobre esta noite"
        assertTrue("${texts()}", await { sees(ask) || down(500f).let { false } })
        tap(ask)
        down(10_000f)
        val was = place()
        assertTrue("all of it is in sight: ${texts()}", was > 0)
        end()
        assertTrue("it was at $was and is at ${place()}", await { place() == was })
    }

    @Test
    fun `the day that Hoje was on, in both of its forms`() {
        aDay()
        open()
        val written = Regex("\\b${day.dayOfMonth} (de )?\\p{L}{3}")
        for (classic in listOf(false, true)) {
            app.features.update { it.copy(todayClassic = classic) }
            ViewModelProvider(activity)[HealthViewModel::class.java].showDay(day)
            settle(1500)
            val said = texts().filter { written in it }
            assertTrue("classic $classic: ${texts()}", said.isNotEmpty())
            end()
            assertTrue("classic $classic, it said $said, and now ${texts().take(20)}", await { texts().containsAll(said) })
        }
    }

    private fun window() = inFront().map(::words).filter { it.isNotEmpty() }

    private fun assertComesBack(page: Route) {
        val was = window()
        assertTrue("$page: $was", was.size > 3)
        end()
        assertTrue("$page, it said $was, and now ${window()}", await { window() == was })
    }

    @Test
    fun `an address about to be typed, and what another app was given`() {
        SharedAccess.create(app, "Tasker", setOf(AccessGrant.Scope.STEPS), validDays = 1, pastDays = 7)
        open()
        for ((page, opens) in listOf(SettingsPage.SYNC_INTEGRATIONS to "Webhook HTTPS", SettingsPage.SHARED_ACCESS to "Tasker")) {
            go(Route.SettingsSub(page))
            tap(opens)
            assertComesBack(Route.SettingsSub(page))
            back()
        }
    }

    /** That it was open is written down, and nothing of what stood in it. */
    @Test
    fun `a chart being read as a list`() {
        val start = at(23, date = day.minusDays(1))
        aDay()
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, at(7), zone.rules.getOffset(Instant.ofEpochSecond(start)).totalSeconds, 180, 300, 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, at(2), SleepStage.DEEP), HealthStore.Stage(at(2), at(7), SleepStage.LIGHT)), "band",
        )
        open()
        val pages = Period.entries.map { Route.MetricDetail(Metric.HEART_RATE, day, it) } + Route.Sleep(day)
        for (page in pages) {
            go(page)
            if (page is Route.Sleep) tap("Leituras da noite")
            tap("Ver em texto")
            val told = window().drop(TITLE)
            val kept = savedState()
            assertEquals("$page is written down", emptyList<String>(), told.filter { it in kept })
            assertComesBack(page)
            back()
        }
    }

    private companion object {
        /** A window begins with two ways to close it, and its title. */
        const val TITLE = 3

        const val UNSAVED = "As alterações só vão para a pulseira quando você salvar."
    }
}
