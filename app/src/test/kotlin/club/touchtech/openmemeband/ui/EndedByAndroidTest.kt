package club.touchtech.openmemeband.ui

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertTrue
import org.junit.Test

/** What someone was in the middle of is still there when Android ended the app in the background meanwhile. */
class EndedByAndroidTest : RealApp() {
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

    private companion object {
        const val UNSAVED = "As alterações só vão para a pulseira quando você salvar"
    }
}
