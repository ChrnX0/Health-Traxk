package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every button that writes to the band or deletes something, tapped to the end, with what the band kept. */
class WriteAndDeleteTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    /** [other] is a band that has what the Band 10 lacks. */
    private fun openConnected(other: Boolean = false) {
        open()
        if (other) band.connect(0xF7EFFF3FL, "M0000B1", "Outra pulseira") else band.connect()
        settle(1500)
    }

    private fun contacts() = Message(band.sos!!).let { it.all(2) + it.all(4) }.map { Message(it).text(1) }
    private fun sosOn() = Message(band.sos!!).int(1) == 1

    private fun addContact(name: String, number: String) {
        tap("Digitar um número")
        type("Nome", name)
        type("Número de telefone", number)
        tap("Adicionar")
        assertSees("Contatos de emergência salvos")
    }

    @Test
    fun `an emergency contact is added, removed and brought back`() {
        openConnected(other = true)
        go(Route.SosContacts)
        addContact("Ana", "11 98888-7777")
        assertEquals(1, contacts().size)
        assertSees("Ana")
        tap("Remover")
        assertSees("Remover Ana")
        tap("Cancelar")
        assertEquals(1, contacts().size)
        tap("Remover")
        tap("Remover")
        assertSees("Contato removido")
        assertEquals(0, contacts().size)
        tap("Desfazer")
        assertTrue(await { contacts().size == 1 })
        assertSees("Ana")
    }

    @Test
    fun `without anyone to call SOS doesn't stay on`() {
        openConnected(other = true)
        go(Route.SosContacts)
        flip(0)
        assertSees("Adicione primeiro um contato")
        assertFalse(sosOn())
        addContact("Ana", "11988887777")
        flip(0)
        assertTrue(await { sosOn() })
        // A slow band has it before the screen says so.
        assertTrue(await { nodes().any { it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On } })
        tap("Remover")
        tap("Remover")
        assertTrue("SOS is on and calls nobody", await { contacts().isEmpty() && !sosOn() })
        // Shown after the message about the switch.
        assertTrue("$texts", await { sees("Desfazer") })
        tap("Desfazer")
        assertTrue(await { contacts().size == 1 && sosOn() })
    }

    @Test
    fun `an alarm set for Monday to Friday repeats on those days`() {
        openConnected()
        go(Route.Alarms)
        tap("06:30 Todos os dias")
        tap("Seg. a sex.")
        tap("Salvar")
        assertSees("Alarme salvo na pulseira")
        assertEquals(5 to 31, band.alarmRepeat(band.alarmAt(6, 30)!!))
        assertSees("06:30 Seg. a sex.")
    }

    @Test
    fun `an alarm the band keeps with other days isn't called saved`() {
        openConnected()
        band.keepsDays = false
        go(Route.Alarms)
        tap("06:30 Todos os dias")
        tap("Seg. a sex.")
        tap("Salvar")
        assertSees("A pulseira guardou o alarme de outro jeito")
        assertFalse(sees("Alarme salvo na pulseira"))
    }

    @Test
    fun `an alarm is deleted and brought back`() {
        openConnected()
        go(Route.Alarms)
        tap("06:30 Todos os dias")
        tap("Excluir")
        tap("Excluir")
        assertSees("Alarme excluído")
        assertEquals(null, band.alarmAt(6, 30))
        tap("Desfazer")
        assertTrue(await { band.alarms.size == 2 })
        assertSees("06:30")
    }

    @Test
    fun `a task is deleted and brought back`() {
        openConnected()
        go(Route.Tasks)
        tap("Pagar a conta de luz")
        tap("Excluir")
        tap("Excluir")
        assertSees("Tarefa excluída")
        assertEquals(0, band.tasks.size)
        tap("Desfazer")
        assertTrue(await { band.tasks.size == 1 })
        assertSees("Pagar a conta de luz")
    }

    @Test
    fun `a task is ticked at once, before the band has said so`() {
        openConnected()
        go(Route.Tasks)
        assertSees("Pagar a conta de luz")
        band.reads = Answers.SILENCE
        tap("Concluir")
        assertTrue("$texts", nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Concluída" })
        // It never does.
        val told = await { sees("Tarefas: não foi possível salvar. A pulseira não respondeu.") }
        assertTrue("$texts", told)
        assertTrue(await { nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Pendente" } })
    }

    @Test
    fun `a city is removed and brought back`() {
        openConnected()
        go(Route.WorldClocks)
        tap("Remover")
        assertTrue("$texts", await { band.clocks.isEmpty() })
        tap("Desfazer")
        assertTrue(await { band.clocks.size == 1 })
    }

    private val texts get() = texts().distinct().take(60)

    @Test
    fun `a band app and a face leave only after the question`() {
        band.apps += SimulatedBand.QuickApp("com.example.timer", "Cronômetro")
        openConnected()
        go(Route.FacesApps)
        assertSees("Cronômetro")
        tap("Remover")
        assertSees("da pulseira?")
        tap("Cancelar")
        assertEquals(1, band.apps.size)
        tap("Remover")
        tap("Remover")
        assertSees("App removido")
        assertEquals(0, band.apps.size)
        assertGone("Cronômetro")
    }

    @Test
    fun `an app the band keeps isn't called removed`() {
        band.apps += SimulatedBand.QuickApp("com.example.timer", "Cronômetro")
        openConnected()
        go(Route.FacesApps)
        band.writes = Answers.NO
        tap("Remover")
        tap("Remover")
        settle(4_000)
        assertFalse(sees("App removido"))
        assertSees("Cronômetro")
    }

    @Test
    fun `the always-on screen and raise to wake keep the hours when the mode changes`() {
        openConnected(other = true)
        go(Route.DisplayLock)
        assertSees("Tela sempre ativa")
        tap("Inteligente")
        assertTrue("$texts", await { Message(band.alwaysOn.value).int(1) != 1 })
        assertEquals(8, Message(band.alwaysOn.value).message(2)?.int(1))
        tap("Sempre")
        settle(600)
        assertEquals(7, Message(band.raiseToWake.value).message(2)?.int(1))
    }

    @Test
    fun `erasing the band needs the typed word`() {
        openConnected()
        tap("Controle")
        val before = band.commands.size
        go(Route.ControlHistory)
        back()
        if (!sees("Apagar e desvincular")) tap("Conexão")
        tap("Apagar e desvincular")
        type("Digite APAGAR", "APAGA")
        assertFalse("2/0" in band.commands.drop(before))
        type("Digite APAGAR", "apagar")
        tap("Apagar pulseira")
        assertTrue(await { "2/0" in band.commands })
        assertSees("Comando enviado")
    }

    @Test
    fun `a period is deleted, brought back, and everything can go`() {
        openConnected()
        app.features.cycle.setEnabled(true)
        app.features.cycle.periodStarted(java.time.LocalDate.now().minusDays(2))
        go(Route.Cycle)
        assertSees("Histórico")
        tap("Excluir")
        assertSees("Excluir esta menstruação?")
        tap("Excluir")
        assertSees("Menstruação excluída")
        assertEquals(0, app.features.cycle.data.value.periods.size)
        tap("Desfazer")
        assertEquals(1, app.features.cycle.data.value.periods.size)
        tap("Excluir todos os dados do ciclo")
        tap("Cancelar")
        assertEquals(1, app.features.cycle.data.value.periods.size)
        tap("Excluir todos os dados do ciclo")
        tap("Excluir todos os dados do ciclo")
        assertSees("Dados do ciclo excluídos")
        assertEquals(0, app.features.cycle.data.value.periods.size)
        assertFalse(app.features.cycle.data.value.enabled)
    }

    @Test
    fun `a life mode changes the band and puts it back`() {
        openConnected()
        go(Route.LifeModes)
        // Nothing is chosen for the person: without a reason there is nothing to turn on.
        assertTrue(texts().toString(), SemanticsProperties.Disabled in find("Ligar até") { SemanticsActions.OnClick in it.config }.config)
        tap("Viagem")
        assertSees("Desligar os despertadores")
        val before = Message(band.heartRate.value).int(2)
        for (i in 0..2) flip(i)
        settle(300)
        tap("Ligar até")
        assertTrue("$texts", await { sees("Encerrar agora") && !sees("Falando com a pulseira") })
        assertTrue("the alarm is off: $texts", !band.alarmOn(1))
        tap("Encerrar agora")
        assertTrue("$texts", await { band.alarmOn(1) && !sees("Falando com a pulseira") })
        assertEquals(before, Message(band.heartRate.value).int(2))
        assertGone("Encerrar agora")
    }
}
