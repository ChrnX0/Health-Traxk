package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The alerts of heart rate and blood oxygen on a Band 10: one that shows as on has to be one its sensors go by. */
class AlertsThatRingTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun start(model: String = SimulatedBand.BAND_10) {
        open(width = 384)
        band.connect(model = model)
        settle(1500)
    }

    private fun openPage(page: SettingsPage, model: String = SimulatedBand.BAND_10) {
        start(model)
        go(Route.SettingsSub(page))
    }

    private fun oxygen(measuring: Boolean = true, alert: Boolean = false, limit: Int = 90) =
        Fields().bool(1, true).int(2, if (measuring) 2 else 0).int(3, 0).message(4, Fields().bool(1, alert).int(2, limit)).encode()

    private fun heart(measuring: Boolean = true, every: Int = 10, high: Boolean = true, low: Boolean = false) =
        Fields().bool(1, !measuring).int(2, every).bool(3, high).int(4, 120).message(8, Fields().bool(1, low).int(2, 40)).encode()

    /** On or off, and the limit, as the band's sensors go by it. */
    private fun lowOxygen() = Message(band.spo2.inUse).message(4)?.let { it.int(1) to it.int(2) }

    private fun measuresOxygen() = Message(band.spo2.inUse).int(2)

    private fun every() = Message(band.heartRate.inUse).int(2)

    private fun switch(name: String): SemanticsNode = find(name) { it.config.contains(SemanticsProperties.ToggleableState) }

    private fun isOn(name: String) = switch(name).config[SemanticsProperties.ToggleableState] == ToggleableState.On

    private fun canChange(name: String) = !switch(name).config.contains(SemanticsProperties.Disabled)

    private fun chosen() = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)

    /** Opens what the profile that [which] picks would change, once the band has told what it has: until then its button is off. */
    private fun seeChanges(which: (List<SemanticsNode>) -> SemanticsNode) {
        fun buttons() = nodes().filter { words(it) == "Ver mudanças" && !it.config.contains(SemanticsProperties.Disabled) }
        assertTrue("${texts()}", await { buttons().isNotEmpty() })
        which(buttons()).config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    // ------------------------------------------------------------------ Blood oxygen

    @Test
    fun `a low oxygen alert turned on is one the band goes by`() {
        band.spo2.value = oxygen(alert = false)
        openPage(SettingsPage.BLOOD_OXYGEN)
        tap(LOW_OXYGEN)
        assertSees(CONFIRMED)
        assertEquals(1 to 90, lowOxygen())
        assertTrue(isOn(LOW_OXYGEN))
        assertEquals(listOf("90%"), chosen())
    }

    @Test
    fun `turned off it is off, and turned on again it has the limit it had`() {
        band.spo2.value = oxygen(alert = true, limit = 85)
        openPage(SettingsPage.BLOOD_OXYGEN)
        assertSees("85%")
        tap(LOW_OXYGEN)
        assertSees(CONFIRMED)
        assertFalse("the band says 0 for the limit, and that is no other value", sees(KEPT))
        assertEquals(0, lowOxygen()?.first)
        assertGone("85%")
        tap(LOW_OXYGEN)
        assertTrue("${lowOxygen()}", await { lowOxygen() == 1 to 85 })
        assertSees("85%")
        assertEquals(listOf("85%"), chosen())
        assertFalse(sees(KEPT))
    }

    @Test
    fun `a Band 10 measures all day or never, and its alert needs that`() {
        band.spo2.value = oxygen(measuring = false, alert = true, limit = 85)
        openPage(SettingsPage.BLOOD_OXYGEN)
        assertSees(ALL_DAY)
        assertSees("Também durante o sono")
        assertFalse("there is nothing to choose from", sees("Quando medir"))
        assertFalse(isOn(ALL_DAY))
        assertSees("Só funciona com a medição ligada")
        assertFalse(canChange(LOW_OXYGEN))
        assertFalse("the limit of an alert that can't ring", sees("85%"))
        tap(ALL_DAY)
        assertSees(CONFIRMED)
        assertEquals(2, measuresOxygen())
        assertTrue(isOn(ALL_DAY))
        assertEquals("the alert as it was", 1 to 85, lowOxygen())
        assertTrue(canChange(LOW_OXYGEN))
        assertSees("Só fora do sono, depois de 10 min abaixo do limite")
        assertEquals(listOf("85%"), chosen())
        tap(ALL_DAY)
        assertTrue("${measuresOxygen()}", await { measuresOxygen() == 0 })
        assertSees("Só funciona com a medição ligada")
    }

    @Test
    fun `a band that has during sleep still offers it`() {
        openPage(SettingsPage.BLOOD_OXYGEN, model = SimulatedBand.ANOTHER)
        assertSees("Quando medir")
        tap("Durante o sono")
        assertTrue("${measuresOxygen()}", await { measuresOxygen() == 1 })
        assertFalse(sees(ALL_DAY))
        assertFalse("nobody has read when its alert rings", sees("Só fora do sono"))
    }

    @Test
    fun `what a band has is shown even when it doesn't offer that`() {
        band.spo2.value = Fields().bool(1, false).int(2, 2).int(3, 10).message(4, Fields().bool(1, false).int(2, 90)).encode()
        openPage(SettingsPage.BLOOD_OXYGEN, model = SimulatedBand.ANOTHER)
        assertSees("Quando medir")
        assertTrue("${chosen()}", "Dia todo" in chosen())
    }

    @Test
    fun `a limit the band can't use doesn't leave its alert half on`() {
        band.spo2.value = oxygen(alert = false)
        openPage(SettingsPage.BLOOD_OXYGEN)
        assertSees(ALL_DAY)
        app.features.bandSettings.write(SettingKind.SPO2, SpO2Settings(mode = 2, lowAlert = true, lowThreshold = 70).applyTo(oxygen()))
        assertSees("A pulseira recusou")
        assertTrue("on, and with no use", await { Message(band.spo2.value).message(4)?.int(1) == 0 })
        assertFalse(isOn(LOW_OXYGEN))
        settle(1_500)
        assertFalse("read again, it is still off", isOn(LOW_OXYGEN))
    }

    // ------------------------------------------------------------------ Heart rate

    @Test
    fun `measured every 30 minutes the alerts say that they don't work, and one tap makes them`() {
        band.heartRate.value = heart(every = 30)
        openPage(SettingsPage.HEART_RATE)
        assertSees(STOPPED)
        assertSees("Com medições a cada 30 min, a pulseira não avisa de frequência alta nem baixa")
        tap("Medir a cada 10 min")
        assertGone(STOPPED)
        assertTrue("${every()}", await { every() == 10 })
        assertEquals("the alert as it was", 1 to 120, Message(band.heartRate.inUse).let { it.int(3) to it.int(4) })
        assertTrue("${chosen()}", "10 min" in chosen())
    }

    @Test
    fun `with nothing measured through the day they don't work either`() {
        band.heartRate.value = heart(measuring = false, every = 1, high = false, low = true)
        openPage(SettingsPage.HEART_RATE)
        assertSees(STOPPED)
        assertSees("Sem medir durante o dia, a pulseira não avisa de frequência alta nem baixa")
        tap("Ligar a medição")
        assertGone(STOPPED)
        assertTrue(await { Message(band.heartRate.inUse).int(1) == 0 })
        assertEquals("as often as before", 1, every())
        assertTrue(isOn("Medir durante o dia"))
    }

    @Test
    fun `measuring again every 30 minutes wouldn't be enough`() {
        band.heartRate.value = heart(measuring = false, every = 30)
        openPage(SettingsPage.HEART_RATE)
        assertSees("Sem medir durante o dia")
        tap("Medir a cada 10 min")
        assertGone(STOPPED)
        assertTrue("${every()}", await { Message(band.heartRate.inUse).int(1) == 0 && every() == 10 })
    }

    @Test
    fun `it is said only while an alert is on that can't ring`() {
        band.heartRate.value = heart(every = 30, high = false)
        openPage(SettingsPage.HEART_RATE)
        assertSees(LOW_HEART)
        assertFalse(sees(STOPPED))
        tap(LOW_HEART)
        assertSees(STOPPED)
        tap(LOW_HEART)
        assertGone(STOPPED)
        tap("1 min")
        tap(LOW_HEART)
        assertTrue(await { Message(band.heartRate.inUse).message(8)?.int(1) == 1 })
        assertFalse(sees(STOPPED))
    }

    // ------------------------------------------------------------------ Where else it is told

    @Test
    fun `Controle and the page of the day don't promise an alert that can't ring`() {
        band.heartRate.value = heart(every = 30)
        band.spo2.value = oxygen(measuring = false, alert = true, limit = 85)
        start()
        go(Tab.BAND)
        tap("O que ela mede")
        assertSees("A cada 30 min · alertas parados")
        assertFalse(sees("acima de 120"))
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("A cada 30 min · alertas parados")
        assertFalse(sees("acima de 120"))
        back()
        go(Route.MetricDetail(Metric.SPO2))
        assertSees("Sob demanda · alertas parados")
        assertFalse(sees("abaixo de 85"))
    }

    @Test
    fun `an alert that can ring is told with its limit`() {
        band.heartRate.value = heart(every = 10)
        band.spo2.value = oxygen(alert = true, limit = 85)
        start()
        go(Tab.BAND)
        tap("O que ela mede")
        assertSees("A cada 10 min · alerta acima de 120 bpm")
        assertSees("Dia todo · alerta abaixo de 85%")
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("A cada 10 min · alerta acima de 120")
        back()
        go(Route.MetricDetail(Metric.SPO2))
        assertSees("Dia todo · alerta abaixo de 85%")
    }

    @Test
    fun `without an alert none is said to be stopped`() {
        band.heartRate.value = heart(every = 30, high = false)
        band.spo2.value = oxygen(measuring = false)
        start()
        go(Tab.BAND)
        tap("O que ela mede")
        assertSees("A cada 30 min")
        assertFalse(sees("parados"))
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("A cada 30 min · sem alertas")
        back()
        go(Route.MetricDetail(Metric.SPO2))
        assertSees("Sob demanda · sem alertas")
    }

    @Test
    fun `the sleep profile leaves a Band 10 measuring oxygen`() {
        band.spo2.value = oxygen(measuring = false)
        openPage(SettingsPage.SENSOR_PROFILES)
        seeChanges { it.first() }
        assertSees("Desativado → Dia todo")
        tap("Enviar à pulseira")
        assertTrue("${measuresOxygen()}", await { measuresOxygen() == 2 })
    }

    @Test
    fun `the profile that stops the alerts says so first`() {
        band.heartRate.value = heart(every = 10)
        openPage(SettingsPage.SENSOR_PROFILES)
        assertSees("Frequência cardíaca a cada 30 minutos, sem os alertas de frequência alta e baixa.")
        seeChanges { it.last() }
        assertSees("A cada 10 min → A cada 30 min")
        tap("Enviar à pulseira")
        assertTrue("${every()}", await { every() == 30 })
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertSees(STOPPED)
    }

    @Test
    fun `the travel mode says it too`() {
        start()
        go(Route.LifeModes)
        tap("Viagem")
        assertSees("Mede menos para a bateria durar mais, e os alertas de batimentos param.")
    }

    private companion object {
        const val ALL_DAY = "Medir o dia todo"
        const val LOW_OXYGEN = "Alertar sobre saturação baixa"
        const val LOW_HEART = "Alertar sobre frequência baixa"
        const val STOPPED = "Alertas parados"
        const val CONFIRMED = "Confirmado pela pulseira"
        const val KEPT = "A pulseira ficou com outro valor"
    }
}
