package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What comes in at the top of a page is seen there. A list keeps its place by the card that it shows first, so one that comes in above it, as the
 * data is read or something happens, would be out of sight. The screen is a low one: on a tall one every card fits, and none is hidden.
 */
class TopOfThePageTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private var more by mutableStateOf(false)

    @After
    fun over() {
        app.features.find.stopRinging(tellBand = false)
        band.disconnect()
    }

    private fun low() = open(width = 384, height = 640)

    private fun list() = nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }

    /** How far the page has moved from its top. */
    private fun moved(): Float {
        val range = list().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("every card fits, which proves nothing", range.maxValue() > 0)
        return range.value()
    }

    /** Whether some of [text] is on the screen: a list also has ready what is just outside it. */
    private fun seen(text: String) = nodes().any { text in words(it) && it.boundsInWindow.height > 0 }

    @Test
    fun `a page opens at its top`() {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        (1L..40L).map(today::minusDays).forEach { day ->
            val start = day.atStartOfDay(zone)
            app.features.health.store.putMinutes(start.offset.totalSeconds, (480..1200 step 20).map { MinuteSample(start.toEpochSecond() + it * 60, steps = 60 + it / 20, heartRate = 60 + it / 40) })
        }
        low()
        go(Route.MetricDetail(Metric.STEPS, today.minusDays(9)))
        assertSees("Faltam")
        assertEquals("Dia", 0f, moved())
        for (period in listOf("Semana", "Mês")) {
            tap(period)
            assertSees("Média por dia")
            assertEquals(period, 0f, moved())
        }
    }

    private fun cards() {
        low()
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                PushedScreen("Página", {}) {
                    if (more) item(key = "new") { Text("Cartão novo") }
                    items(20, key = { it }) { Text("Cartão $it", Modifier.height(120.dp)) }
                }
            }
        }
        assertSees("Cartão 0")
    }

    @Test
    fun `at the top, a card that comes in above the others is seen`() {
        cards()
        more = true
        settle(600)
        assertTrue("${moved()}", seen("Cartão novo"))
        more = false
        settle(600)
        assertTrue("${moved()}", seen("Cartão 0"))
    }

    @Test
    fun `further down, a card that comes in above moves nothing`() {
        cards()
        list().config[SemanticsActions.ScrollBy].action?.invoke(0f, 500f)
        settle(300)
        fun at() = nodes().first { words(it) == "Cartão 4" }.positionInWindow.y
        val before = at()
        more = true
        settle(600)
        assertFalse(seen("Cartão novo"))
        assertEquals(before, at())
    }

    @Test
    fun `a set is added, and the page shows the rest that begins`() {
        low()
        go(Route.StrengthSession(System.currentTimeMillis() / 1000))
        type("Exercício", "Supino")
        find("Carga em kg") { SemanticsActions.SetText in it.config }.config[SemanticsActions.OnClick].action?.invoke()
        type("Carga em kg", "40")
        fun writing() = nodes().any { it.config.getOrNull(SemanticsProperties.Focused) == true }
        assertTrue(writing())
        tap("Adicionar série")
        assertTrue("${moved()}", seen("Descanso"))
        assertFalse("the keyboard is still over the rest of the page", writing())
    }

    @Test
    fun `a session is ended from the middle of its page, and what was done is seen from its beginning`() {
        val start = System.currentTimeMillis() / 1000 - 1_800
        app.putSession(start, *Array(6) { "Exercício ${it + 1}" to "8x60 8x60" })
        low()
        go(Route.StrengthSession(start, alone = true))
        assertSees("Encerrar")
        list().config[SemanticsActions.ScrollBy].action?.invoke(0f, 900f)
        settle(300)
        assertTrue(moved() > 0)
        tap("Encerrar")
        assertTrue(await { StrengthLogStore.sessions(app).single().ended })
        settle(600)
        assertEquals(0f, moved())
        assertTrue(seen("Exercício 1"))
        tap("Desfazer")
        assertTrue(await { !StrengthLogStore.sessions(app).single().ended })
        settle(600)
        assertFieldSeen()
    }

    private fun assertFieldSeen() = assertTrue("the fields of the next set are out of sight, ${moved()}", seen("Exercício Exercício ") || seen("Carga em kg"))

    @Test
    fun `the fields under the sets go back over them when the session goes on, and the page goes along`() {
        val start = System.currentTimeMillis() / 1000 - 1_800
        app.putSession(start, *Array(6) { "Exercício ${it + 1}" to "8x60 8x60" })
        low()
        go(Route.StrengthSession(start, alone = true))
        tap("Encerrar")
        assertTrue(await { StrengthLogStore.sessions(app).single().ended })
        list().config[SemanticsActions.ScrollBy].action?.invoke(0f, 9_000f)
        settle(300)
        tap("Anotar mais séries")
        assertFieldSeen()
        assertTrue(moved() > 0)
        tap("Desfazer")
        assertTrue(await { !StrengthLogStore.sessions(app).single().ended })
        settle(600)
        assertFieldSeen()
        assertEquals(0f, moved())
    }

    @Test
    fun `the band looks for the phone, and Controle shows how to stop it`() {
        low()
        band.connect()
        go(Tab.BAND)
        app.features.find.onBand(Incoming.FindPhone(start = true))
        assertSees("Sua pulseira está procurando este celular")
        assertTrue("${moved()}", seen("Sua pulseira está procurando este celular"))
    }
}
