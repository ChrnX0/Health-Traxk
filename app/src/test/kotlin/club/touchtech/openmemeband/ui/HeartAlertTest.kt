package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band's own limits, and where the page says how a change ended. */
class HeartAlertTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun openPage(page: SettingsPage = SettingsPage.HEART_RATE, height: Int = 3600) {
        open(height = height)
        band.connect()
        settle(1500)
        go(Route.SettingsSub(page))
    }

    private fun heart(high: Int, highOn: Boolean = true, low: Int = 40, lowOn: Boolean = false) =
        Fields().bool(1, false).int(2, 10).bool(3, highOn).int(4, high).message(8, Fields().bool(1, lowOn).int(2, low)).encode()

    private fun highOnBand() = Message(band.heartRate.value).int(4)

    private fun pills(): List<SemanticsNode> = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.config.contains(SemanticsProperties.Selected) }

    private fun chosen() = pills().filter { it.config[SemanticsProperties.Selected] }.map(::words)

    private fun top(text: String) = nodes().first { text in words(it) }.boundsInRoot.top

    /** Where the answer is, and that it is there only once. */
    private fun answer(text: String): Float {
        assertEquals("'$text' on screen", 1, nodes().count { text in words(it) })
        return top(text)
    }

    @Test
    fun `every limit offered for a high heart rate is one the band keeps`() {
        band.heartRate.value = heart(high = 120)
        openPage()
        assertSees("150 bpm")
        val offered = pills().map(::words).filter { it.endsWith(" bpm") }
        val refused = offered.filterNot { label ->
            tap(label)
            await { !sees("Enviando") }
            highOnBand() == label.removeSuffix(" bpm").toInt()
        }
        assertEquals("offered and not kept", emptyList<String>(), refused)
        assertEquals(SimulatedBand.HIGH_LIMITS.map { "$it bpm" }, offered)
    }

    @Test
    fun `a limit the list no longer has still shows while the band has it`() {
        band.heartRate.value = heart(high = 125)
        openPage()
        assertSees("125 bpm")
        assertTrue("${chosen()}", "125 bpm" in chosen())
        // Another alert on the same message still goes through.
        flip(2)
        assertTrue(await { Message(band.heartRate.value).message(8)?.int(1) == 1 })
        assertEquals(125, highOnBand())
        tap("130 bpm")
        assertTrue(await { highOnBand() == 130 })
        assertGone("125 bpm")
    }

    @Test
    fun `how a change ended is told once, beside what was tapped`() {
        band.heartRate.value = heart(high = 120, lowOn = true)
        openPage()
        assertSees("150 bpm")
        band.writes = Answers.YES_BUT_KEEPS
        tap("130 bpm")
        assertSees(KEPT)
        assertTrue("under the limits of the high alert", answer(KEPT) > top("150 bpm") && answer(KEPT) < top("Alertar sobre frequência baixa"))
        tap("45 bpm")
        assertTrue(await { answer(KEPT) > top("50 bpm") })
        tap("30 min")
        assertTrue(await { answer(KEPT) > top("30 min") && answer(KEPT) < top("Alertas cardíacos") })
        settle(1_000)
        assertFalse("no message over the options as well", sees("manteve outro valor"))
    }

    @Test
    fun `blood oxygen tells it beside what was tapped too`() {
        openPage(SettingsPage.BLOOD_OXYGEN)
        assertSees("85%")
        band.writes = Answers.NO
        tap("Durante o sono")
        assertSees(REFUSED)
        assertTrue(answer(REFUSED) < top("Frequência"))
        tap("10 min")
        assertTrue(await { answer(REFUSED) > top("10 min") && answer(REFUSED) < top("Alertar sobre saturação baixa") })
        tap("85%")
        assertTrue(await { answer(REFUSED) > top("85%") })
        assertFalse(sees("manteve o valor anterior"))
    }

    @Test
    fun `sleep tracking doesn't tell the news of a heart rate alert`() {
        band.heartRate.value = heart(high = 120)
        openPage()
        assertSees("150 bpm")
        band.writes = Answers.YES_BUT_KEEPS
        tap("130 bpm")
        assertSees(KEPT)
        back()
        go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING))
        settle(1_000)
        assertFalse(sees(KEPT))
    }

    @Test
    fun `an answer that comes after the page is closed is still told`() {
        band.heartRate.value = heart(high = 120)
        openPage()
        assertSees("150 bpm")
        band.writes = Answers.SILENCE
        band.reads = Answers.SILENCE
        tap("130 bpm")
        back()
        assertSees("a pulseira não respondeu")
    }

    @Test
    fun `the answer out of sight is told in a message`() {
        band.heartRate.value = heart(high = 120, lowOn = true)
        openPage(height = 420)
        band.writes = Answers.YES_BUT_KEEPS
        // The last option of a card that goes on below the edge of the screen.
        tap("45 bpm")
        assertSees("manteve outro valor")
    }

    @Test
    fun `the times to stand up say how it ended on the sheet`() {
        open()
        band.connect()
        settle(1500)
        tap("Controle")
        tap("O que ela mede")
        tap("Lembretes para levantar")
        assertSees("Lembrar de me mexer")
        band.writes = Answers.YES_BUT_KEEPS
        val before = nodes().count { KEPT in words(it) }
        tap("Pausar os lembretes")
        // One on the row of Controle behind the sheet, and one on the sheet itself.
        assertTrue(await { nodes().count { KEPT in words(it) } == before + 2 })
    }

    private companion object {
        const val KEPT = "A pulseira ficou com outro valor"
        const val REFUSED = "A pulseira recusou"
    }
}
