package club.touchtech.openmemeband.ui

import android.content.ComponentName
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.WristRing
import club.touchtech.openmemeband.health.WristRingStore
import club.touchtech.openmemeband.ui.band.tried
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The page of the phone's alarm on the wrist: the setting, what is missing for it, what became of the last one, and a try. It keeps
 * away from 06:30, when the band's own alarm rings and the app leaves the wrist to it.
 */
class PhoneAlarmScreenTest : InTheMorning() {
    private val band by lazy { SimulatedBand(app) }
    private val wrist get() = band.alarmPage

    /** A new simulated band has an alarm at 06:30, and about that time the app leaves the wrist to it. These tests run at any hour. */
    @Before
    fun noAlarmsOfItsOwn() = band.alarms.clear()

    private fun allow(yes: Boolean) {
        val listener = ComponentName(app, BandNotificationListener::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", if (yes) listener else "")
    }

    /** The clock that comes with Samsung's phones is on this one. */
    private fun samsungs() = shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = "com.sec.android.app.clockpackage" })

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

    /** All that was on the screen while the page opened, looked at twice in each frame. */
    private fun seenOpening(): Set<String> {
        val looper = shadowOf(Looper.getMainLooper())
        val page = activity.window.decorView
        val canvas = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        val seen = mutableSetOf<String>()
        ViewModelProvider(activity)[Navigator::class.java].push(Route.PhoneAlarm)
        repeat(60) {
            looper.idleFor(Duration.ofMillis(8))
            if (page.isLayoutRequested) {
                page.measure(View.MeasureSpec.makeMeasureSpec(page.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(page.height, View.MeasureSpec.EXACTLY))
                page.layout(page.left, page.top, page.right, page.bottom)
            }
            page.draw(canvas)
            seen += texts()
        }
        return seen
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
        assertTrue("it is still on", await { !app.features.state.value.phoneAlarm })
        flip(0)
        assertTrue("it is still off", await { app.features.state.value.phoneAlarm })
        assertFalse("there is nothing to ask for", sees("Permitir acesso às notificações"))
    }

    @Test
    fun `turned off without access, nothing is asked for`() {
        openPage(on = true, access = false)
        flip(0)
        assertTrue("it is still on", await { !app.features.state.value.phoneAlarm })
        assertFalse(sees("Permitir acesso às notificações"))
    }

    @Test
    fun `Samsung's clock says itself what it does and obeys the wrist, so no access is asked for`() {
        samsungs()
        openPage(access = false)
        flip(0)
        assertTrue("it is still off", await { app.features.state.value.phoneAlarm })
        assertSees("Última vez")
        assertFalse(sees("Permitir acesso às notificações"))
        assertFalse(sees("Sem acesso às notificações"))
    }

    @Test
    fun `what each clock can't do is told`() {
        openPage()
        assertSees("Quando não resta soneca, o despertador continua tocando até você desligar")
        assertSees("Um timer do celular também pode tocar no pulso. Um despertador que só vibra pode passar despercebido.")
        dropScreen()
        samsungs()
        open()
        go(Route.PhoneAlarm)
        assertSees("Quando não resta soneca, o despertador continua tocando até você desligar")
        assertSees("Um timer do celular, ou um despertador de outro app, também pode tocar no pulso, mas o botão da pulseira pode não desligá-lo.")
        assertFalse("it does notice one that only vibrates", sees("só vibra"))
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
            WristRing.NO_SNOOZE to "Adiado no pulso, mas não dava para adiar no celular, que continuou tocando",
            WristRing.NO_REPLY to "A pulseira não respondeu. Pode não ter tocado",
            WristRing.REFUSED to "A pulseira recusou o pedido",
            WristRing.OUT_OF_REACH to "A pulseira estava fora de alcance",
            WristRing.OWN_ALARM to "Nessa hora havia um alarme da própria pulseira, e o app deixou só ele",
        )
        for (end in WristRing.entries) {
            WristRingStore.keep(app, sevenPastMidnight(), end)
            assertSees(told.getValue(end))
            assertEquals("one at a time", 1, written().distinct().count { it in told.values })
        }
        assertTrue("${texts()}", written().any { it.startsWith("Última vez: ") && it.endsWith("00:07") })
    }

    @Test
    fun `the seal goes once an alarm rang there`() {
        openPage()
        assertSees("em teste")
        app.features.settingMemory.proved(PhoneSettings.PHONE_ALARM)
        assertGone("em teste")
        dropScreen()
        open()
        assertFalse("it was there for a moment", seenOpening().any { "em teste" in it })
    }

    @Test
    fun `tried from here, the band rings and what was done on the wrist is told`() {
        openPage()
        assertSees("A pulseira toca por até 1 minuto, e o celular fica quieto")
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        assertSees("A pulseira deve estar tocando. Desligue ou adie nela")
        assertEquals("with the hour of now", System.currentTimeMillis() / 1_000.0, wrist.page!!.at!!.toDouble(), 60.0)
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
        assertFalse("it is old by now", seenOpening().any { "Funcionou" in it })
        assertSees("A pulseira toca por até")
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        back()
        assertFalse("it rings, and it wasn't known at once", seenOpening().any { "A pulseira toca por até" in it })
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
    fun `a band that doesn't know it says no, in the colour of what went wrong, and it is read aloud`() {
        openPage()
        val usual = colour("A pulseira toca por até")
        tap("Testar na pulseira")
        assertTrue("the wrist doesn't ring", await { wrist.page != null })
        wrist.turnOff()
        assertSees("Funcionou")
        assertEquals("nothing went wrong", usual, colour("Funcionou"))
        wrist.known = false
        tap("Testar na pulseira")
        assertSees("A pulseira recusou o pedido")
        assertNotEquals(usual, colour("A pulseira recusou o pedido"))
        assertTrue(find("A pulseira recusou o pedido") { true }.config.contains(SemanticsProperties.LiveRegion))
    }

    @Test
    fun `one of the band's own alarms at this hour, the try leaves it alone`() {
        val now = LocalTime.now()
        band.alarms += 3 to SimulatedBand.alarm(now.hour, now.minute, on = true)
        openPage()
        assertTrue("the band's alarms weren't read", await { app.features.alarms.last.value != null })
        tap("Testar na pulseira")
        assertSees("Um alarme da própria pulseira toca agora. Teste de novo em 2 minutos")
        assertEquals("it was sent all the same", 0, wrist.rings)
    }

    @Test
    fun `what became of a try has its own words, without the phone's alarm in them`() {
        open()
        val told = WristRing.entries.associateWith { app.getString(it.tried).replace('\u00a0', ' ') }
        assertEquals("A pulseira tocou por 1 minuto, e ninguém mexeu nela", told[WristRing.UNTOUCHED])
        assertEquals("A pulseira não respondeu. Pode não ter tocado", told[WristRing.NO_REPLY])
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
        for ((scale, samsungs) in listOf(1f to false, 1.5f to false, 1.5f to true)) {
            if (samsungs) samsungs()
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
