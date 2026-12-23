package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each screen says when the band refuses, stays silent or keeps its own value. */
class BandAnswersTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun openConnected(reads: Answers = Answers.YES) {
        open()
        band.reads = reads
        band.connect()
        settle(1500)
    }

    @Test
    fun `an alarm the band refuses says so and goes back`() {
        openConnected()
        go(Route.Alarms)
        assertSees("06:30")
        band.writes = Answers.NO
        flip(0)
        assertSees(REFUSED)
        settle(1_500)
        assertTrue("the message stays long enough to read", sees(REFUSED))
        assertTrue(band.alarmOn(1))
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

    @Test
    fun `quick replies the band refuses stay typed, and it is told`() {
        openConnected()
        go(Route.QuickReplies)
        assertSees("Já te ligo")
        band.writes = Answers.NO
        type("Já te ligo", "Estou dirigindo")
        tap("Salvar na pulseira")
        assertSees(REFUSED)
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
        openConnected()
        go(Route.DisplayLock)
        band.writes = Answers.NO
        tap("Idioma da pulseira")
        assertSees("Idioma da pulseira: a pulseira recusou")
        band.writes = Answers.YES
        settle(6_000)
        tap("Idioma da pulseira")
        assertSees("Idioma da pulseira: a pulseira confirmou")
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

    @Test
    fun `a band without emergency contacts says so`() {
        openConnected()
        band.sos = null
        go(Route.SosContacts)
        assertSees("A pulseira não oferece contatos de emergência")
    }

    private companion object {
        const val REFUSED = "A pulseira recusou a mudança"
    }
}
