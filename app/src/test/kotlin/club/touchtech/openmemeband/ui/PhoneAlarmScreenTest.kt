package club.touchtech.openmemeband.ui

import android.content.ComponentName
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.WristRing
import club.touchtech.openmemeband.health.WristRingStore
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of the phone's alarm on the wrist: the setting, what is missing for it, what became of the last one, and a try. */
class PhoneAlarmScreenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val wrist get() = band.alarmPage

    private fun allow(yes: Boolean) {
        val listener = ComponentName(app, BandNotificationListener::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", if (yes) listener else "")
    }

    private fun openPage(on: Boolean = false, access: Boolean = true, connected: Boolean = true, fontScale: Float = 1f, width: Int = 411) {
        allow(access)
        open(fontScale = fontScale, width = width)
        if (on) app.features.update { it.copy(phoneAlarm = true) }
        if (connected) {
            band.connect()
            settle(1500)
        }
        go(Route.PhoneAlarm)
    }

    private fun button(label: String) = find(label) { it.config.getOrNull(SemanticsActions.OnClick) != null }

    private fun sevenPastMidnight() = LocalDate.now().atTime(LocalTime.of(0, 7)).atZone(ZoneId.systemDefault()).toEpochSecond()

    @Test
    fun `turned on here, it is told in the history of changes, and undone there`() {
        openPage()
        flip(0)
        assertTrue(await { app.features.state.value.phoneAlarm })
        go(Route.ControlHistory)
        assertSees("Despertador do celular no pulso")
        tap("Desfazer")
        assertTrue("it is still on", await { !app.features.state.value.phoneAlarm })
    }

    @Test
    fun `found in Controle by what one calls it, with how it stands`() {
        open()
        band.connect()
        settle(1500)
        tap("Controle")
        for (word in listOf("despertador", "soneca", "acordar")) {
            type("Buscar qualquer ajuste", word)
            assertSees("Despertador do celular no pulso em teste Desativado")
            if (word != "acordar") tap("Limpar")
        }
        tap("Despertador do celular no pulso")
        assertSees("Tocar também na pulseira")
    }

    @Test
    fun `found among the band's alarms, also out of its reach`() {
        open()
        go(Route.Alarms)
        assertSees("Despertador do celular no pulso Desativado")
        tap("Despertador do celular no pulso")
        flip(0)
        back()
        assertSees("Despertador do celular no pulso Ativado")
    }

    @Test
    fun `turned on without access to the notifications, it asks for it and says what is missing`() {
        openPage(access = false)
        assertFalse("it isn't on", sees("o botão dela não desliga"))
        flip(0)
        assertSees("Permitir acesso às notificações")
        assertTrue("whatever the answer", await { app.features.state.value.phoneAlarm })
        tap("Fechar painel")
        assertSees("Sem acesso às notificações, a pulseira toca, mas o botão dela não desliga nem adia o despertador do celular")
        tap("Permitir")
        assertSees("Permitir acesso às notificações")
        tap("Fechar painel")
        leave()
        allow(true)
        comeBack()
        assertGone("Sem acesso às notificações")
        flip(0)
        flip(0)
        assertFalse("there is nothing to ask for", sees("Permitir acesso às notificações"))
    }

    @Test
    fun `before the first one it says that none was noticed`() {
        openPage()
        assertFalse("nobody asked it to look", sees("Última vez"))
        flip(0)
        assertSees("Última vez")
        assertSees("O app ainda não percebeu nenhum despertador tocando")
    }

    @Test
    fun `what became of the last one is told, with the hour`() {
        openPage()
        val told = mapOf(
            WristRing.TOLD to "A pulseira foi avisada, e o despertador parou no celular",
            WristRing.UNTOUCHED to "Tocou no pulso, e ninguém mexeu na pulseira",
            WristRing.OFF to "Desligado no pulso, e o celular parou",
            WristRing.SNOOZED to "Adiado no pulso, e o celular adiou junto",
            WristRing.WENT_ON to "Respondido no pulso, mas o celular continuou tocando",
            WristRing.NO_REPLY to "A pulseira não respondeu. Pode não ter tocado",
            WristRing.REFUSED to "A pulseira recusou o pedido",
            WristRing.OUT_OF_REACH to "A pulseira estava fora de alcance",
            WristRing.OWN_ALARM to "Nessa hora havia um alarme da própria pulseira, e o app deixou só ele",
        )
        for (end in WristRing.entries) {
            WristRingStore.keep(app, sevenPastMidnight(), end)
            assertSees(told.getValue(end))
            assertEquals("one at a time", 1, texts().distinct().count { it in told.values })
        }
        assertTrue("${texts()}", texts().any { it.startsWith("Última vez: ") && it.endsWith("00:07") })
    }

    @Test
    fun `the seal goes once an alarm rang there`() {
        openPage()
        assertSees("em teste")
        app.features.settingMemory.proved(PhoneSettings.PHONE_ALARM)
        assertGone("em teste")
    }

    @Test
    fun `tried from here, the band rings and what was done on the wrist is told`() {
        openPage()
        assertSees("A pulseira toca por até 1 minuto, e o celular fica quieto")
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        assertSees("A pulseira deve estar tocando. Desligue ou adie nela")
        wrist.turnOff()
        assertSees("Funcionou: você desligou na pulseira")
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring again", await { wrist.page != null })
        assertGone("Funcionou")
        wrist.putOff()
        assertSees("Funcionou: você adiou na pulseira")
        assertEquals("no alarm of the phone's rang", null, WristRingStore.last(app))
        assertFalse("nor was one seen to work", PhoneSettings.PHONE_ALARM in app.features.settingMemory.records.value.proven)
        assertFalse("and the setting is as it was", app.features.state.value.phoneAlarm)
    }

    @Test
    fun `what a try brought is told on this visit only`() {
        openPage()
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        wrist.turnOff()
        assertSees("Funcionou")
        rotate()
        assertSees("Funcionou")
        back()
        go(Route.PhoneAlarm)
        assertSees("A pulseira toca por até")
        assertFalse("it is old by now", sees("Funcionou"))
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        back()
        go(Route.PhoneAlarm)
        assertSees("A pulseira deve estar tocando")
        wrist.turnOff()
        assertSees("Funcionou")
    }

    @Test
    fun `a try is stopped from here`() {
        openPage()
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        tap("Parar")
        assertTrue("the wrist still rings", await { wrist.page == null })
        assertSees("Testar na pulseira")
        assertSees("A pulseira toca por até 1 minuto, e o celular fica quieto")
    }

    @Test
    fun `a band that doesn't know it says no`() {
        openPage()
        wrist.known = false
        tap("Testar na pulseira")
        assertSees("A pulseira recusou o pedido")
    }

    @Test
    fun `carried away during a try, it is told`() {
        openPage()
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        band.disconnect()
        assertSees("A pulseira saiu de alcance antes de responder")
    }

    @Test
    fun `out of reach there is nothing to try`() {
        openPage(connected = false)
        assertSees("Conecte a pulseira para testar")
        assertTrue(button("Testar na pulseira").config.contains(SemanticsProperties.Disabled))
    }

    @Test
    fun `nothing is cut, on a narrow screen or with large text`() {
        for (scale in listOf(1f, 1.5f)) {
            openPage(on = true, access = false, fontScale = scale, width = 384)
            WristRingStore.keep(app, sevenPastMidnight(), WristRing.OWN_ALARM)
            assertSees("00:07")
            tap("Testar na pulseira")
            assertTrue("the wrist doesn't ring", await { wrist.page != null })
            assertSees("A pulseira deve estar tocando")
            assertEquals("at $scale", emptyList<String>(), cutTexts() + brokenWords() + unnamed())
            wrist.turnOff()
            assertSees("Funcionou")
            band.disconnect()
            dropScreen()
        }
        open()
    }
}
