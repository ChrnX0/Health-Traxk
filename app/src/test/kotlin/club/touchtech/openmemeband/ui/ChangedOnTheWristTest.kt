package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.LifeModeSwitch
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band has menus of its own, and tells the phone nothing about most of what is changed there: the app only knows by asking again. */
class ChangedOnTheWristTest : RealUse() {
    @Test
    fun `what was changed on the wrist shows when the app is opened again`() {
        use()
        tap("Controle")
        assertRow("Alarmes", "06:30")
        assertRow("Mostradores e apps", "Clássico")
        leave()
        band.alarms[0] = 1 to SimulatedBand.alarm(7, 15, on = true)
        band.faces.forEach { it.current = it.name == "Montanha azul" }
        comeBack()
        assertRow("Alarmes", "07:15")
        assertRow("Mostradores e apps", "Montanha azul")
    }

    @Test
    fun `an open page shows what is changed on the wrist`() {
        use()
        go(Route.Alarms)
        assertSees("06:30")
        band.alarms[0] = 1 to SimulatedBand.alarm(7, 15, on = true)
        assertSees("07:15")
        assertGone("06:30")
        back()
        go(Route.Tasks)
        assertSees("Pagar a conta de luz")
        band.tasks[0] = 1 to SimulatedBand.task("Regar as plantas")
        assertSees("Regar as plantas")
        assertGone("Pagar a conta de luz")
        back()
        go(Route.WorldClocks)
        assertSees("Lisboa")
        band.clocks.clear()
        assertGone("Lisboa")
        back()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        val before = texts()
        band.faces.forEach { it.current = it.name == "Montanha azul" }
        val moved = await { texts() != before }
        assertTrue("the face in use is still the old one: ${texts()}", moved)
    }

    @Test
    fun `an alarm that rang once isn't the next one any more`() {
        band.alarms.clear()
        band.alarms += 1 to once(6, 30, on = true)
        atHour(6, 27)
        use()
        tap("Controle")
        assertRow("Alarmes", "06:30")
        // It rings, is dismissed on the wrist, and the band switches it off without a word.
        later(4)
        band.alarms[0] = 1 to once(6, 30, on = false)
        val gone = await { "06:30" !in row("Alarmes") }
        assertTrue("still the next one: ${row("Alarmes")}", gone)
    }

    @Test
    fun `an alarm that rang once isn't the next one with the band out of reach`() {
        band.alarms.clear()
        band.alarms += 1 to once(6, 30, on = true)
        atHour(6, 27)
        use()
        tap("Controle")
        assertRow("Alarmes", "06:30")
        band.carryAway()
        val away = await { !app.bandManager.connection.isReady }
        assertTrue("the band is still in reach", away)
        assertRow("Alarmes", "06:30")
        tap("Hoje")
        val onToday = await { texts().any { "06:30" in it } }
        assertTrue("Hoje says nothing of the alarm: ${texts()}", onToday)
        // The phone lies on the table until after it rang.
        leave()
        asleep(1)
        later(4)
        comeBack()
        val left = await { texts().none { "06:30" in it } }
        assertTrue("still the next one on Hoje: ${texts()}", left)
        tap("Controle")
        val gone = await { row("Alarmes").isNotEmpty() && "06:30" !in row("Alarmes") }
        assertTrue("still the next one: ${row("Alarmes")}", gone)
    }

    @Test
    fun `a mode doesn't switch on again an alarm that was off on the wrist`() {
        band.alarms.clear()
        band.alarms += 1 to once(6, 30, on = true)
        band.alarms += 2 to SimulatedBand.alarm(9, 0, on = true)
        use()
        val read = await { app.features.alarms.book.value != null }
        assertTrue("no alarms were read", read)
        band.alarms[0] = 1 to once(6, 30, on = false)
        throughAMode()
        assertEquals("the one that was off", false, band.alarmOn(1))
        assertEquals("the one that was on", true, band.alarmOn(2))
    }

    @Test
    fun `a mode doesn't put back an alarm for once whose time went by`() {
        band.alarms.clear()
        band.alarms += 1 to once(6, 30, on = true)
        band.alarms += 2 to SimulatedBand.alarm(6, 40, on = true)
        band.alarms += 3 to once(9, 0, on = true)
        atHour(6, 0)
        use()
        val read = await { app.features.alarms.book.value != null }
        assertTrue("no alarms were read", read)
        throughAMode { later(60) }
        assertEquals("06:30, for a day that is over", false, band.alarmOn(1))
        assertEquals("06:40, every day", true, band.alarmOn(2))
        assertEquals("09:00, still to come", true, band.alarmOn(3))
    }

    /** Starts a mode that switches the alarms off, and ends it on the same day putting them back. */
    private fun throughAMode(meanwhile: () -> Unit = {}) {
        val modes = app.features.lifeModes
        modes.start(LifeMode.TRAVEL, LocalDate.now().plusDays(2), silence = false, alarmsOff = true, measure = false)
        val off = await { modes.status.value == LifeModeSwitch.Status.CONFIRMED && band.alarms.none { (id, _) -> band.alarmOn(id) == true } }
        assertTrue("the alarms weren't switched off: ${modes.status.value}", off)
        meanwhile()
        modes.shown()
        modes.end(LifeModeStore.periods(app).last(), putBack = true)
        val back = await { modes.status.value.let { it == LifeModeSwitch.Status.CONFIRMED || it == LifeModeSwitch.Status.NOT_CONFIRMED } }
        assertTrue("the mode didn't end: ${modes.status.value}", back)
        assertEquals(LifeModeSwitch.Status.CONFIRMED, modes.status.value)
    }

    @Test
    fun `changing one option leaves alone the one changed on the wrist`() {
        use()
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        val on = await { Message(band.heartRate.value).int(1) == 1 || texts().size > 4 }
        assertTrue("the page is empty: ${texts()}", on)
        val was = Message(band.heartRate.value).int(1)
        settle(1_000) // read as the page opened, and not again before the switch is touched
        // The sleep menu of the band keeps the breathing rate in the message that also has the heart rate alerts.
        band.heartRate.value = band.heartRate.value + Fields().int(11, 2).encode()
        flip(0)
        val written = await { Message(band.heartRate.value).int(1) != was }
        assertTrue("the switch didn't reach the band", written)
        assertEquals("the breathing rate as left on the wrist", 2, Message(band.heartRate.value).int(11))
    }

    @Test
    fun `a switch of Controle leaves alone what was just changed on the wrist`() {
        band.model = SimulatedBand.ANOTHER // a Band 10 never tells whether it checks the rhythm
        band.heartRate.value = band.heartRate.value + Fields().int(10, 2).encode()
        use()
        tap("Controle")
        tap("O que ela mede")
        val rhythm = "Verificar ritmo irregular"
        assertSees(rhythm)
        settle(1_500) // read as the tab opened, and not again for a minute
        band.heartRate.value = band.heartRate.value + Fields().int(11, 2).encode()
        find(rhythm) { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }.config[SemanticsActions.OnClick].action?.invoke()
        val written = await { Message(band.heartRate.value).int(10) == 1 }
        assertTrue("the switch didn't reach the band", written)
        assertEquals("the breathing rate as left on the wrist", 2, Message(band.heartRate.value).int(11))
    }

    @Test
    fun `what the band confirmed isn't said of another value chosen on the wrist`() {
        use()
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertSees("Lido da pulseira · ")
        val old = band.heartRate.value
        flip(0)
        assertSees("Confirmado pela pulseira")
        band.heartRate.value = old
        val gone = await { !sees("Confirmado pela pulseira") }
        assertTrue("it is still said to be confirmed: ${texts()}", gone)
    }

    @Test
    fun `an option shows as the band has it although the answer after login got lost`() {
        val option = "Só com a pulseira no corpo"
        use()
        tap("Controle")
        assertRow(option, "Ativado")
        band.carryAway()
        val away = await { !app.bandManager.connection.isReady }
        assertTrue("the band is still in reach", away)
        leave()
        band.onlyWorn = 2
        band.deafTo += "2/14"
        val before = band.commands.count { it == "2/14" }
        band.turnOn()
        connected()
        val asked = await { band.commands.count { it == "2/14" } >= before + 3 }
        assertTrue("not asked after login", asked)
        settle(3_000) // it is still busy with those for a moment, and the next look is a minute away
        band.deafTo.clear()
        comeBack()
        assertRow(option, "Desativado")
    }

    private fun once(hour: Int, minute: Int, on: Boolean) = Fields().message(2, Fields().int(1, hour).int(2, minute)).int(3, 0).bool(5, on).int(7, 2).encode()
}
