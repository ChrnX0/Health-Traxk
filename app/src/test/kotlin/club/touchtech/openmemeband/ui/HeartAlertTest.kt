package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.BandMonitors
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band's own limits, and where the page says how a change ended. */
class HeartAlertTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun openPage(page: SettingsPage = SettingsPage.HEART_RATE, height: Int = 3600, model: String = SimulatedBand.BAND_10) {
        open(height = height)
        band.connect(model = model)
        settle(1500)
        go(Route.SettingsSub(page))
    }

    private fun heart(high: Int, highOn: Boolean = true, low: Int = 40, lowOn: Boolean = false) =
        Fields().bool(1, false).int(2, 10).bool(3, highOn).int(4, high).message(8, Fields().bool(1, lowOn).int(2, low)).encode()

    private fun highOnBand() = Message(band.heartRate.value).int(4)

    private fun pills(): List<SemanticsNode> = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.config.contains(SemanticsProperties.Selected) }

    private fun chosen() = pills().filter { it.config[SemanticsProperties.Selected] }.map(::words)

    private fun top(text: String) = nodes().first { text in words(it) }.boundsInRoot.top

    /** Waits for the answer [text] to be told under [below] and over [above], never in two places at once. */
    private fun assertTold(text: String, below: String? = null, above: String? = null) {
        val told = await {
            val at = nodes().filter { text in words(it) }.map { it.boundsInRoot.top }
            assertTrue("'$text' told ${at.size} times at once", at.size <= 1)
            at.any { (below == null || it > top(below)) && (above == null || it < top(above)) }
        }
        assertTrue("'$text' isn't under '$below' and over '$above': ${texts().distinct().take(80)}", told)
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
        assertEquals(BandMonitors.HIGH_LIMITS.map { "$it bpm" }, offered)
    }

    @Test
    fun `a limit the list no longer has still shows while the band has it`() {
        band.heartRate.value = heart(high = 125)
        openPage(model = SimulatedBand.ANOTHER) // a Band 10 never has such a limit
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

    /** Between the switch called [alert] and the first of its options, over the start of that one. */
    private fun assertNamed(alert: String, first: String) {
        val (name, option) = nodes().filter { words(it) == "Limite" }.map { it.boundsInRoot } to pills().first { words(it) == first && it.boundsInRoot.top > top(alert) }
        val (box, dp) = option.boundsInRoot to option.layoutInfo.density.density
        assertEquals("over '$first' under '$alert': $name, and that one at $box", 1, name.count { it.top > top(alert) && box.top - it.bottom in 7 * dp..9 * dp && abs(it.left - box.left) < 1 })
    }

    /** Right under a switch and its note, nothing told what the figures were of. */
    @Test
    fun `the limits of an alert stand under a name of their own`() {
        band.heartRate.value = heart(high = 120, lowOn = true)
        openPage()
        assertSees("150 bpm")
        assertNamed("Alertar sobre frequência alta", "100 bpm")
        assertNamed("Alertar sobre frequência baixa", "40 bpm")
    }

    @Test
    fun `so does the limit of blood oxygen`() {
        openPage(SettingsPage.BLOOD_OXYGEN, model = SimulatedBand.ANOTHER)
        assertSees("85%")
        assertNamed("Alertar sobre saturação baixa", "80%")
    }

    /** Three changes the band answers "ok" to and doesn't keep, [answerMs] after each message. */
    private fun changesNotKept(answerMs: Long) {
        band.heartRate.value = heart(high = 120, lowOn = true)
        openPage()
        assertSees("150 bpm")
        band.writes = Answers.YES_BUT_KEEPS
        band.answerMs = answerMs
        tap("130 bpm")
        assertTold(KEPT, below = "150 bpm", above = "Alertar sobre frequência baixa")
        tap("45 bpm")
        assertTold(KEPT, below = "50 bpm")
        tap("30 min")
        assertTold(KEPT, below = "30 min", above = "Alertas cardíacos")
        settle(1_000)
        assertFalse("no message over the options as well", sees("manteve outro valor"))
    }

    @Test
    fun `how a change ended is told once, beside what was tapped`() = changesNotKept(answerMs = 40)

    @Test
    fun `an answer that comes before the screen is drawn is told once too`() = changesNotKept(answerMs = 0)

    @Test
    fun `an answer that takes its time is told once too`() = changesNotKept(answerMs = 400)

    @Test
    fun `blood oxygen tells it beside what was tapped too`() {
        openPage(SettingsPage.BLOOD_OXYGEN, model = SimulatedBand.ANOTHER) // a Band 10 has no choice of how often
        assertSees("85%")
        band.writes = Answers.NO
        tap("Durante o sono")
        assertTold(REFUSED, above = "Intervalo entre medições")
        tap("10 min")
        assertTold(REFUSED, below = "10 min", above = "Alertar sobre saturação baixa")
        tap("85%")
        assertTold(REFUSED, below = "85%")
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
        // The row, which opens the times. The switch in it has the same name, and is there as soon as the band has told how it is.
        find("Lembretes para levantar") { SemanticsActions.OnClick in it.config && SemanticsProperties.ToggleableState !in it.config }
            .config[SemanticsActions.OnClick].action?.invoke()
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
