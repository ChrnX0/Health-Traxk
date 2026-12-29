package club.touchtech.openmemeband.ui

import android.Manifest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/** What each screen says when the band refuses, stays silent or keeps its own value. */
class BandAnswersTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun openConnected(reads: Answers = Answers.YES, model: String = SimulatedBand.BAND_10) {
        open()
        band.reads = reads
        band.connect(model = model)
        settle(1500)
    }

    @Test
    fun `an alarm the band refuses says so and goes back`() {
        openConnected()
        go(Route.Alarms)
        assertSees("06:30")
        band.writes = Answers.NO
        flip(0)
        assertSees("Alarmes: a pulseira recusou a mudança")
        settle(1_500)
        assertTrue("the message stays long enough to read", sees("Alarmes: a pulseira recusou a mudança"))
        assertTrue(band.alarmOn(1))
    }

    /** The band says yes to the switch and keeps the alarm as it was. What the message says, the history has to say too. */
    @Test
    fun `an alarm that the band leaves as it was isn't noted as changed`() {
        openConnected()
        go(Route.Alarms)
        assertSees("06:30")
        band.writes = Answers.YES_BUT_KEEPS
        flip(0)
        assertSees("Alarmes: a pulseira manteve o valor anterior")
        assertTrue(band.alarmOn(1))
        go(Route.ControlHistory)
        assertSees("A pulseira ficou com outro valor")
        assertGone("Confirmado pela pulseira")
    }

    @Test
    fun `lists the band refuses to send aren't shown as empty`() {
        openConnected(reads = Answers.NO)
        for (screen in listOf(Route.Alarms, Route.Tasks, Route.WorldClocks, Route.FacesApps, Route.Vibrations, Route.QuickReplies)) {
            go(screen)
            assertSees("A pulseira recusou responder")
            if (screen != Route.QuickReplies) back()
        }
        band.reads = Answers.YES
        tap("Tentar novamente")
        assertSees("Não posso falar agora")
    }

    /** Without a profile they stay on the phone: all that went to the band is whether it buzzes. */
    @Test
    fun `goals that the band didn't get aren't said to be on it`() {
        openConnected()
        app.features.update { it.copy(profile = null) }
        tap("Editar")
        assertSees("Configure o perfil primeiro.")
        val before = band.goalAlert.value
        tap("Vibrar ao atingir uma meta")
        tap("Salvar metas")
        assertEquals(listOf("Metas salvas"), texts().filter { it.startsWith("Metas salvas") })
        assertTrue("the buzz", await { !before.contentEquals(band.goalAlert.value) })
    }

    @Test
    fun `apps and workouts changed together both reach the band`() {
        openConnected(model = SimulatedBand.ANOTHER) // a Band 10 always lists the same workouts
        go(Route.BandLayout)
        assertSees("Clima")
        flip(0)
        tap("Treinos")
        await { nodes().any { it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On } }
        flip(0)
        val menu = band.appMenu.value
        val workouts = band.workoutList.value
        band.busyMs = band.answerMs
        tap("Salvar")
        assertTrue("the apps", await { !menu.contentEquals(band.appMenu.value) })
        assertTrue("the workouts", await { !workouts.contentEquals(band.workoutList.value) })
    }

    /** They were on their way as the connection ended. */
    @Test
    fun `answers that come after the band has gone tell nothing of it`() {
        openConnected()
        val features = app.features
        fun told() = features.bandSettings.values.value.keys
        assertTrue("${told()}", await { SettingKind.HEART_RATE in told() && features.alarms.book.value != null })
        band.answerMs = 500
        features.bandSettings.retry(SettingKind.HEART_RATE)
        features.alarms.refresh()
        band.disconnect()
        assertTrue("${told()}", await { told().isEmpty() && features.alarms.book.value == null })
        pass(Duration.ofSeconds(2))
        assertEquals(emptySet<SettingKind>(), told())
        assertNull("its alarms", features.alarms.book.value)
    }

    @Test
    fun `no apps on the band is in the plural`() {
        openConnected()
        tap("Controle")
        assertTrue("${texts()}", await { texts().any { "2 mostradores · 0 apps" in it.replace('\u00A0', ' ') } })
    }

    @Test
    fun `a task for a time already gone says the band won't remind`() {
        openConnected()
        band.tasks[0] = 1 to SimulatedBand.task("Pagar a conta de luz", year = 2024)
        go(Route.Tasks)
        tap("Pagar a conta de luz")
        assertSees("Esta hora já passou")
        tap("Anual")
        settle(500)
        assertFalse(sees("Esta hora já passou"))
    }

    @Test
    fun `quick replies the band refuses stay typed, and it is told`() {
        openConnected()
        go(Route.QuickReplies)
        assertSees("Já te ligo")
        band.writes = Answers.NO
        type("Já te ligo", "Estou dirigindo")
        tap("Salvar na pulseira")
        assertSees("Respostas rápidas por SMS: a pulseira recusou")
        assertSees("Estou dirigindo")
        assertFalse("Estou dirigindo" in band.replies)
    }

    @Test
    fun `quick replies are saved only once the band has them`() {
        openConnected()
        go(Route.QuickReplies)
        type("Já te ligo", "Estou dirigindo")
        tap("Salvar na pulseira")
        assertSees("Respostas rápidas salvas")
        assertTrue("Estou dirigindo" in band.replies)
    }

    @Test
    fun `what the band has no way to show says how it ended`() {
        openConnected(model = SimulatedBand.ANOTHER) // a Band 10 doesn't answer to the language
        go(Route.DisplayLock)
        band.writes = Answers.NO
        tap("Idioma da pulseira")
        assertSees("Idioma da pulseira: a pulseira recusou")
        band.writes = Answers.YES
        settle(6_000)
        tap("Idioma da pulseira")
        assertSees("Idioma da pulseira: a pulseira confirmou")
    }

    /** A Band 10 of firmware 3.2.7 has no such option. */
    @Test
    fun `alerts can stay hidden while the wrist is down`() {
        openConnected(model = SimulatedBand.ANOTHER)
        go(Route.Alerts)
        tap("Avisos com o pulso abaixado")
        assertTrue(await { band.wristDown == 2 })
        tap("Avisos com o pulso abaixado")
        assertTrue(await { band.wristDown == 1 })
        back()
        tap("Controle")
        type("Buscar qualquer ajuste", "pulso abaixado")
        assertGone("Só com o celular bloqueado")
        assertSees("Avisos com o pulso abaixado")
    }

    @Test
    fun `a band that can't tell the wrist is down gets no switch for it`() {
        openConnected()
        go(Route.Alerts)
        assertSees("Só com o celular bloqueado")
        assertFalse(sees("Avisos com o pulso abaixado"))
        band.disconnect()
        band.wristDown = 0
        band.connect(model = SimulatedBand.ANOTHER)
        settle(1_500)
        assertSees("Só com o celular bloqueado")
        assertFalse(sees("Avisos com o pulso abaixado"))
    }

    @Test
    fun `a face that won't switch isn't called an install`() {
        openConnected()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        band.writes = Answers.NO
        tap("Usar")
        assertSees("A pulseira não trocou o mostrador")
        assertFalse(sees("Não instalado"))
        assertEquals("Clássico", band.faces.single { it.current }.name)
    }

    /** The list, read again after each of them, counts for more than the yes. */
    @Test
    fun `a face that the band says it changed and didn't is found out`() {
        openConnected()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        band.writes = Answers.YES_BUT_KEEPS
        tap("Usar")
        assertSees("A pulseira não trocou o mostrador")
        tap("Excluir")
        tap("Excluir")
        assertSees("A pulseira não excluiu o mostrador")
        assertSees("Montanha azul")
    }

    @Test
    fun `a face that changed counts as changed, also when the band's yes got lost`() {
        band.faces += SimulatedBand.Face("905", "Ponteiros", current = false, removable = true)
        openConnected()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        band.writes = Answers.YES_UNHEARD
        tap("Usar")
        assertSees("Mostrador definido")
        assertEquals("Montanha azul", band.faces.single { it.current }.name)
        tap("Excluir")
        tap("Excluir")
        assertSees("Mostrador excluído")
        assertGone("Ponteiros")
    }

    /** Its list, read right after the yes, still has them as they were. */
    @Test
    fun `what the band does a moment after it was told to counts as done`() {
        band.faces += SimulatedBand.Face("905", "Ponteiros", current = false, removable = true)
        band.apps += SimulatedBand.QuickApp("com.example.timer", "Cronômetro")
        band.looks.lagMs = 1_500
        band.miniApps.goneMs = 4_000
        openConnected()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        tap("Usar")
        assertSees("Mostrador definido")
        tap("Excluir")
        tap("Excluir")
        assertSees("Mostrador excluído")
        assertGone("Ponteiros")
        tap("Remover")
        tap("Remover")
        assertSees("App removido")
        assertGone("Cronômetro")
    }

    /** It says nothing when an app is removed: only its list tells, and there is none. */
    @Test
    fun `an app isn't said to be removed when the band has gone quiet`() {
        band.apps += SimulatedBand.QuickApp("com.example.timer", "Cronômetro")
        openConnected()
        go(Route.FacesApps)
        assertSees("Cronômetro")
        band.writes = Answers.SILENCE
        band.reads = Answers.SILENCE
        tap("Remover")
        tap("Remover")
        assertSees("A pulseira não respondeu")
        assertFalse(sees("App removido"))
    }

    @Test
    fun `a band without emergency contacts says so`() {
        openConnected(model = SimulatedBand.ANOTHER) // a Band 10 isn't even asked
        band.sos = null
        go(Route.SosContacts)
        assertSees("A pulseira não oferece contatos de emergência")
    }

    @Test
    fun `an alarm that is off stays off when its time is edited`() {
        openConnected()
        go(Route.Alarms)
        tap("09:00 Todos os dias")
        tap("Seg. a sex.")
        tap("Salvar")
        assertTrue(await { "17/2" in band.commands })
        settle(600)
        assertFalse(band.alarmOn(band.alarmAt(9, 0)!!))
    }

    @Test
    fun `with the band away nobody claims to know its apps`() {
        open()
        go(Route.Navigation)
        assertSees("Pulseira desconectada")
        assertFalse(sees("Não instalado"))
    }

    @Test
    fun `a log that never goes to the band doesn't promise it will`() {
        openConnected()
        app.features.cycle.setEnabled(true)
        go(Route.Cycle)
        assertSees("Não é enviado à pulseira por causa do sexo informado no perfil")
        assertFalse(sees("Será enviado à pulseira"))
    }

    @Test
    fun `the report asked for where it says what went wrong tells when it couldn't be written`() {
        // As on a phone with no room left for a file.
        File(app.cacheDir, "shared").writeText("")
        openConnected()
        go(Tab.BAND)
        band.disconnect(LinkState.Failed(LinkError.REJECTED))
        tap("Por quê?")
        tap("Compartilhar registros")
        assertSees("Não foi possível exportar o arquivo.")
    }

    @Test
    fun `setting up says what went wrong, not always that the band is far`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        open(setup = true)
        band.connect()
        settle(1500)
        type("Cole ou digite a chave", "00112233445566778899aabbccddeeff")
        band.disconnect(LinkState.Failed(LinkError.NOT_BOUND))
        tap("Salvar e conectar")
        band.disconnect(LinkState.Failed(LinkError.NOT_BOUND))
        assertSees("Pulseira sem conta vinculada")
        assertFalse(sees("Chave recusada"))
        band.disconnect(LinkState.Failed(LinkError.REJECTED))
        assertGone("Pulseira sem conta vinculada")
    }

    @Test
    fun `a key the phone can't store is told, and stays typed`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        open(setup = true)
        band.connect()
        settle(1500)
        type("Cole ou digite a chave", "00112233445566778899aabbccddeeff")
        SoftwareKeyStore.broken = true
        try {
            tap("Salvar e conectar")
            assertSees("O celular não conseguiu guardar a chave")
            assertSees("00112233")
        } finally {
            SoftwareKeyStore.broken = false
        }
    }

    @Test
    fun `alerts don't look on without the access they need`() {
        openConnected()
        go(Route.Alerts)
        assertSees("Notificações na pulseira")
        assertTrue(nodes().first { it.config.contains(SemanticsProperties.ToggleableState) }.config[SemanticsProperties.ToggleableState] == ToggleableState.Off)
    }
}
