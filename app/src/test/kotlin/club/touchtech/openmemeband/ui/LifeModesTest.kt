package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.LifeModeSwitch
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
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

    /** On the page of the alarms, those of the band that were on switched off by a mode. */
    private fun withTheAlarmsOff() {
        choose(alarms = true)
        start()
        val off = await { band.alarms.none { band.alarmOn(it.first) } && sees("A pulseira confirmou.") }
        assertTrue("${texts()}", off)
        go(Route.Alarms)
    }

    private fun end() {
        go(Route.LifeModes)
        tap("Encerrar agora")
    }

    private fun deleteTheAlarm() {
        tap("06:30 Todos os dias")
        tap("Excluir")
        tap("Excluir")
        assertSees("Alarme excluído")
    }

    /** It would be a morning without the alarm, and the app would say that the band has it as before. */
    @Test
    fun `an alarm changed while a mode has it off is on again when it ends`() {
        withTheAlarmsOff()
        tap("06:30 Todos os dias")
        tap("Seg. a sex.")
        tap("Salvar")
        assertSees("Alarme salvo na pulseira")
        assertEquals("changed, it has another number", 0, band.alarmAt(6, 30))
        end()
        val on = await { band.alarmOn(0) }
        assertTrue("still off: ${texts()}", on)
        assertSees("A pulseira confirmou.")
    }

    @Test
    fun `an alarm deleted and brought back while a mode has it off is on again when it ends`() {
        withTheAlarmsOff()
        deleteTheAlarm()
        tap("Desfazer")
        assertSees("Alarme restaurado")
        assertEquals("brought back, it has another number", 0, band.alarmAt(6, 30))
        end()
        val on = await { band.alarmOn(0) }
        assertTrue("still off: ${texts()}", on)
        assertSees("A pulseira confirmou.")
    }

    /** It has the number of the one that was there before. */
    @Test
    fun `an alarm made in the place of one that a mode switched off is left as the person has it`() {
        band.alarms[0] = 0 to SimulatedBand.alarm(6, 30, on = true)
        withTheAlarmsOff()
        deleteTheAlarm()
        tap("Novo alarme")
        tap("OK")
        tap("Salvar na pulseira")
        assertSees("Alarme salvo na pulseira")
        assertEquals("it took the place", 0, band.alarmAt(7, 0))
        flip(0)
        assertTrue("it can't be switched off", await { !band.alarmOn(0) })
        end()
        assertSees(MOVED)
        assertEquals("07:00, which nobody wants on", false, band.alarmOn(0))
        assertFalse("nothing can be put back any more: ${texts()}", sees("continua mudada"))
    }

    @Test
    fun `an alarm changed on the wrist while a mode has it off is told, not passed over`() {
        withTheAlarmsOff()
        band.alarms.removeAll { it.first == 1 }
        band.alarms += 0 to SimulatedBand.alarm(7, 10, on = false)
        end()
        assertSees("A pulseira confirmou, mas $MOVED")
        settle(1_000)
        assertEquals("the page tells it, so no message does: ${texts()}", 1, texts().count { MOVED in it })
        assertEquals("nobody knows whether it was that one", false, band.alarmOn(0))
        assertFalse("nothing can be put back any more: ${texts()}", sees("continua mudada"))
    }

    /** The page has the mode as it was a moment ago. */
    @Test
    fun `an alarm changed since the page was drawn is on again when the mode ends`() {
        withTheAlarmsOff()
        val drawn = LifeModeStore.periods(app).single()
        app.features.alarms.save(app.features.alarms.book.value!!.alarms.single { it.hour == 6 }.copy(hour = 5))
        assertTrue("it wasn't changed", await { band.alarmAt(5, 30) != null })
        val end = runBlocking { app.features.lifeModes.end(drawn, putBack = true)?.await() }
        assertEquals(LifeModeSwitch.Status.CONFIRMED, end)
        assertTrue(band.alarmOn(band.alarmAt(5, 30)!!))
    }

    @Test
    fun `the measuring goes back though the band doesn't list its alarms, which are still owed`() {
        choose(alarms = true, measuring = true)
        start()
        assertTrue("${texts()}", await { !band.alarmOn(1) && minutes() == 1 && sees("A pulseira confirmou.") })
        band.disconnect()
        band.deafTo += "17/0"
        band.connect()
        assertTrue("the band didn't tell what it measures", await { toldWhatItMeasures() })
        tap("Encerrar agora")
        val back = await { minutes() == 10 && sees(NOT_ALL) }
        assertTrue("${minutes()} ${texts()}", back)
        assertSees("1 despertador da pulseira foi desligado.")
        assertFalse("the measuring isn't owed any more: ${texts()}", sees("A medição da pulseira foi mudada."))
        band.deafTo -= "17/0"
        tap("Voltar a pulseira como estava")
        val on = await { band.alarmOn(1) }
        assertTrue("${texts()}", on)
    }

    @Test
    fun `an alarm that isn't there any more is told also after the page was left`() {
        withTheAlarmsOff()
        band.alarms.removeAll { it.first == 1 }
        band.answerMs = 1_000
        end()
        back()
        assertSees("Modos de vida: a pulseira confirmou, mas $MOVED")
    }

    /** From before the app noted what they were. */
    @Test
    fun `a mode begun before an update puts back the alarms by their number`() {
        val yesterday = LocalDate.now().toEpochDay() - 1
        File(app.filesDir, "life_modes.json").writeText(
            """{"periods":[{"id":"old","mode":"SICK","from":${yesterday - 2},"to":$yesterday,"silence":false,"alarms":[1],"sensors":false,"reminded":true}]}""",
        )
        band.alarms[0] = 1 to SimulatedBand.alarm(6, 30, on = false)
        open()
        band.connect()
        assertTrue("the band didn't tell its alarms", await { app.features.alarms.book.value != null })
        go(Route.LifeModes)
        assertSees("1 despertador da pulseira foi desligado.")
        tap("Voltar a pulseira como estava")
        val back = await { band.alarmOn(1) && sees("A pulseira confirmou.") }
        assertTrue("${texts()}", back)
        assertEquals("the one that was off before", false, band.alarmOn(2))
        assertGone("continua mudada")
    }

    @Test
    fun `what a mode switched off is kept whole`() {
        val at = LocalDateTime.of(2026, 12, 24, 13, 0, 7)
        fun was(alarm: BandAlarm) = LifeModes.Was(alarm, at)
        val some = BandAlarm(null, 6, 5, AlarmRepeat.CUSTOM, days = 0b0010101, enabled = true, smart = true)
        val other = BandAlarm(null, 23, 59, AlarmRepeat.OTHER, days = 3, enabled = true, smart = false, rawRepeat = 9)
        val kept = LifeModes.Period(
            "k", LifeMode.SHIFT, 100, 104, silence = true, alarms = listOf(LifeModes.Off(0, listOf(was(some), was(other))), LifeModes.Off(3)),
            sensors = true, reminded = true, since = at, band = "Smart Band 10|…0001",
        )
        LifeModeStore.save(app, kept)
        assertEquals(kept, LifeModeStore.periods(app).single())
    }

    /** The one on the desk has an alarm with the same number. */
    @Test
    fun `a mode puts back the band that it changed, and no other`() {
        choose(alarms = true, measuring = true)
        start()
        assertTrue("${texts()}", await { !band.alarmOn(1) && minutes() == 1 && sees("A pulseira confirmou.") })
        band.disconnect()
        val other = SimulatedBand(app, "AA:BB:CC:DD:EE:02", "SIMULATED/0002")
        other.alarms[0] = 1 to SimulatedBand.alarm(5, 0, on = false)
        other.connect()
        assertTrue("the other band didn't tell it all", await { toldWhatItMeasures() && app.features.alarms.book.value?.alarms?.any { it.hour == 5 } == true })
        tap("Encerrar agora")
        assertSees("Doente acabou: a pulseira continua mudada")
        assertSees("O modo mudou outra pulseira")
        assertFalse("nothing was asked of this one: ${texts()}", sees(NOT_ALL))
        assertTrue("there is nothing on this one to put back", SemanticsProperties.Disabled in find("Voltar a pulseira como estava") { SemanticsActions.OnClick in it.config }.config)
        assertEquals("05:00, which nobody wants on", false, other.alarmOn(1))
        other.disconnect()
        band.connect()
        assertGone("O modo mudou outra pulseira")
        tap("Voltar a pulseira como estava")
        val back = await { band.alarmOn(1) && minutes() == 10 && sees("A pulseira confirmou.") }
        assertTrue("${band.alarmOn(1)} ${minutes()} ${texts()}", back)
        assertGone("continua mudada")
    }

    /** It tells what it measures one setting at a time, for seconds. The button is there from the first of them. */
    @Test
    fun `the measuring goes back on a band that has only just connected`() {
        choose(measuring = true)
        start()
        assertTrue("${texts()}", await { minutes() == 1 && sees("A pulseira confirmou.") })
        band.disconnect()
        // The page has to know that it left, or ending the mode asks for it back at once.
        settle(500)
        tap("Encerrar agora")
        assertSees("Doente acabou: a pulseira continua mudada")
        assertEquals("not asked for yet", LifeModeSwitch.Status.IDLE, app.features.lifeModes.status.value)
        band.answerMs = 1_500
        band.connect()
        tap("Voltar a pulseira como estava")
        assertFalse("it had told it all before the tap", toldWhatItMeasures())
        val back = await { minutes() == 10 && sees("A pulseira confirmou.") }
        assertTrue("${minutes()} ${texts()}", back)
        assertGone("continua mudada")
    }

    /** On the first one 07:10 is off because nobody wants it. */
    @Test
    fun `an alarm changed on another band says nothing of this one's`() {
        band.alarms[1] = 2 to SimulatedBand.alarm(7, 10, on = false)
        withTheAlarmsOff()
        band.disconnect()
        val other = SimulatedBand(app, "AA:BB:CC:DD:EE:02", "SIMULATED/0002")
        other.alarms.removeAll { it.first == 2 }
        other.connect()
        assertTrue("the other band didn't tell its alarms", await { app.features.alarms.book.value?.alarms?.singleOrNull()?.enabled == true })
        val there = app.features.alarms.book.value!!.alarms.single()
        app.features.alarms.save(there.copy(hour = 7, minute = 10))
        assertTrue("it wasn't changed", await { other.alarmAt(7, 10) != null })
        other.disconnect()
        band.connect()
        assertTrue("the first band didn't tell its alarms", await { app.features.alarms.book.value?.alarms?.size == 2 })
        end()
        assertSees("A pulseira confirmou.")
        assertEquals(true, band.alarmOn(1))
        assertEquals(false, band.alarmOn(2))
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
        LifeModeStore.update(app, LifeModeStore.periods(app).single().id) { it.copy(reminded = true) }
        assertSees("A pulseira confirmou.")
        assertTrue(LifeModeStore.periods(app).single().reminded)
    }

    private companion object {
        const val NOT_ALL = "pulseira não confirmou tudo"
        const val MOVED = "nem todo despertador que o modo desligou continua lá como era"

        /** Switches of the page, from the top: the first holds the notifications back. */
        const val ALARMS = 1
        const val MEASURING = 2
    }
}
