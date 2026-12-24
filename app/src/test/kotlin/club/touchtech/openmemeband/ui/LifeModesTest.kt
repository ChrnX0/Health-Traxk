package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.LifeModeSwitch
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A life mode changes the band's alarms and what it measures. What it says it did is what the band has, not what it was asked for. */
class LifeModesTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    /** On the page of modes, connected and with [mode] chosen. */
    private fun choose(mode: String = "Doente", alarms: Boolean = false, measuring: Boolean = false) {
        open()
        band.connect()
        assertTrue("the band didn't tell it all", await { toldWhatItMeasures() && app.features.alarms.book.value != null })
        go(Route.LifeModes)
        tap(mode)
        assertSees("Mudar a medição")
        if (alarms) flip(ALARMS)
        if (measuring) flip(MEASURING)
        settle(300)
    }

    private fun toldWhatItMeasures() = app.features.bandSettings.values.value.keys.containsAll(SensorProfiles.kinds)

    private fun start() = tap("Ligar até")

    /** Every minute while sick, every 30 while travelling. */
    private fun minutes() = Message(band.heartRate.value).int(2)

    @Test
    fun `a mode says when the band refuses to change what it measures`() {
        choose(measuring = true)
        band.writes = Answers.NO
        start()
        assertSees(NOT_ALL)
        settle(1_000)
        assertEquals("the page tells it, so no message does: ${texts()}", 1, texts().count { NOT_ALL in it })
        assertEquals(10, minutes())
        assertFalse("${texts()}", sees("A medição da pulseira foi mudada"))
        band.writes = Answers.YES
        tap("Encerrar agora")
        assertSees("Neste período")
        assertFalse("nothing was changed, so nothing is owed: ${texts()}", sees("acabou: a pulseira continua mudada"))
    }

    /** The band measures the heart less often by now: without a way back it would stay like that. */
    @Test
    fun `a mode that the band takes in part is told, and what it took is owed`() {
        choose("Viagem", measuring = true)
        band.refuses += "8/9"
        start()
        assertSees(NOT_ALL)
        assertEquals(30, minutes())
        assertSees("A medição da pulseira foi mudada.")
        tap("Encerrar agora")
        val back = await { minutes() == 10 && sees("A pulseira confirmou.") }
        assertTrue("${minutes()} ${texts()}", back)
    }

    @Test
    fun `alarms that the band refuses to switch off aren't said to be off`() {
        choose(alarms = true)
        band.writes = Answers.NO
        start()
        assertSees(NOT_ALL)
        assertEquals(true, band.alarmOn(1))
        assertFalse("${texts()}", sees("da pulseira foi desligado"))
    }

    @Test
    fun `while the band is being asked, the page doesn't say what it did yet`() {
        choose(alarms = true)
        band.answerMs = 2_000
        start()
        assertSees("Falando com a pulseira")
        assertSees("Encerrar agora")
        val early = sees("da pulseira foi desligado")
        assertTrue("it was already over", sees("Falando com a pulseira"))
        assertFalse("${texts()}", early)
        assertSees("1 despertador da pulseira foi desligado.")
        assertSees("A pulseira confirmou.")
    }

    /** It could go on for weeks with the alarms off and the battery going faster, and the app would say that all is as before. */
    @Test
    fun `what the band refuses to put back is still owed`() {
        choose(alarms = true, measuring = true)
        start()
        val on = await { band.alarmOn(1) == false && minutes() == 1 && sees("A pulseira confirmou.") }
        assertTrue("${band.alarmOn(1)} ${minutes()} ${texts()}", on)
        band.writes = Answers.NO
        tap("Encerrar agora")
        assertSees(NOT_ALL)
        assertSees("Doente acabou: a pulseira continua mudada")
        assertSees("1 despertador da pulseira foi desligado. A medição da pulseira foi mudada.")
        back()
        go(Tab.TODAY)
        assertSees("Doente acabou: a pulseira continua mudada")
        band.writes = Answers.YES
        go(Route.LifeModes)
        tap("Voltar a pulseira como estava")
        val back = await { band.alarmOn(1) == true && minutes() == 10 && sees("A pulseira confirmou.") }
        assertTrue("${band.alarmOn(1)} ${minutes()} ${texts()}", back)
        assertGone("acabou: a pulseira continua mudada")
    }

    @Test
    fun `what the band didn't confirm is told also after the page was left`() {
        choose(alarms = true)
        band.writes = Answers.NO
        start()
        back()
        assertSees("Modos de vida: a $NOT_ALL")
        // Told once: the page doesn't say it again days later.
        assertEquals(LifeModeSwitch.Status.IDLE, app.features.lifeModes.status.value)
    }

    @Test
    fun `alarms that nobody could ask about aren't passed over`() {
        open()
        val end = runBlocking { app.features.lifeModes.start(LifeMode.SICK, LocalDate.now(), silence = false, alarmsOff = true, measure = false)?.await() }
        assertEquals(LifeModeSwitch.Status.NOT_CONFIRMED, end)
    }

    @Test
    fun `alarms that the band doesn't list aren't passed over, though the measuring is changed`() {
        band.deafTo += "17/0"
        open()
        band.connect()
        assertTrue("the band didn't tell what it measures", await { toldWhatItMeasures() })
        val end = runBlocking { app.features.lifeModes.start(LifeMode.SICK, LocalDate.now(), silence = false, alarmsOff = true, measure = true)?.await() }
        assertEquals(1, minutes())
        assertEquals(LifeModeSwitch.Status.NOT_CONFIRMED, end)
    }

    /** It is given at 19:00 of the last day, whatever the app is doing then. */
    @Test
    fun `a reminder given while the band is being asked isn't given again`() {
        choose(alarms = true)
        start()
        val begun = await { LifeModeStore.periods(app).isNotEmpty() }
        assertTrue("the mode didn't begin", begun)
        LifeModeStore.save(app, LifeModeStore.periods(app).single().copy(reminded = true))
        assertSees("A pulseira confirmou.")
        assertTrue(LifeModeStore.periods(app).single().reminded)
    }

    private companion object {
        const val NOT_ALL = "pulseira não confirmou tudo"

        /** Switches of the page, from the top: the first holds the notifications back. */
        const val ALARMS = 1
        const val MEASURING = 2
    }
}
