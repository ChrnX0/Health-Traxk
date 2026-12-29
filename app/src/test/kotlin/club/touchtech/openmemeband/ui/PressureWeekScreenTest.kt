package club.touchtech.openmemeband.ui

import android.Manifest
import android.bluetooth.BluetoothDevice
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The week of measurements on the page of the blood pressure, from the offer to its end. It is nine in the morning, unless a test says otherwise. */
class PressureWeekScreenTest : RealPressure() {
    private val week get() = app.features.pressureWeek.week.value
    private val title = "Semana de medidas"
    private val why = "Para saber se a pressão em casa é alta ou normal, as diretrizes pedem três medidas de manhã e três à noite, de 4 a 6 dias seguidos. " +
        "O app acompanha e lembra você na hora."
    private val offer = listOf(title, why, "Começar")
    private val before = "Antes, sente-se e descanse 5 minutos. Espere 2 minutos entre uma medida e outra."
    private val byItself = "O app lê o medidor sozinho depois de cada medida."
    private val bandOnly = "O celular não mostra as notificações do app: só a pulseira avisa."

    @After
    fun rightTime() {
        ScreenClock.millis = System::currentTimeMillis
    }

    /** What the page tells anew from here on isn't told because a minute went by. */
    private fun clockStands() = System.currentTimeMillis().let { ScreenClock.millis = { it } }

    /** It began that many days ago, at seven in the morning and eight in the evening. */
    private fun begun(ago: Long, days: Int = 5, reminds: Boolean = false) =
        app.features.pressureWeek.keep(Week(Plan(LocalDate.now().minusDays(ago), days, LocalTime.of(7, 0), LocalTime.of(20, 0)), reminds))

    /** So many readings in the morning of that day, and so many in its evening. */
    private fun measured(back: Long, morning: Int = 3, evening: Int = 3) =
        (0 until morning).map { taken(back, "07:1$it", 126, 78) } + (0 until evening).map { taken(back, "20:1$it", 122, 76) }

    /** What the card says up to its button [last], without the letter and the number over the dots of each day. */
    private fun card(last: String = "Mudar") = between(title, last).filter { it.length > 2 }

    private fun begin() = tap("Começar")

    private fun pick(hour: Int, minute: Int) {
        tap("$hour horas")
        tap("$minute minutos")
        tap("OK")
    }

    private fun can(label: String) = SemanticsProperties.Disabled !in find(label, ::inFront) { SemanticsActions.OnClick in it.config }.config

    private fun onSheet() = inFront().map(::words)

    private fun lengths() = onSheet().filter { it.matches(Regex("\\d dias")) }

    private fun picked() = inFront().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)

    // --- the offer ---

    @Test
    fun `it is offered right after an average that has too few readings`() {
        kept(measured(1))
        page()
        assertEquals(listOf("Relatório em PDF") + offer, between("Relatório em PDF", "30 dias"))
        assertNull("nothing begins, or reminds, by itself", week)
    }

    @Test
    fun `where there are enough of them the offer waits after the readings`() {
        kept((1L..5L).flatMap { measured(it) })
        page()
        assertEquals(listOf("Relatório em PDF"), between("Relatório em PDF", "30 dias"))
        assertEquals(offer, between(title, "Como medir em casa"))
    }

    @Test
    fun `it is offered before the first reading too`() {
        page()
        val from = "Elas vêm do medidor Omron pareado em Controle, ou de outro app pela Conexão Saúde."
        assertEquals(listOf("Nenhuma medida ainda", from) + offer, between("Nenhuma medida ainda", "Como medir em casa"))
    }

    // --- beginning ---

    @Test
    fun `it begins this morning with five days, at seven and at eight, and reminds`() {
        page()
        begin()
        assertOnSheet(title)
        assertOnSheet("Começa hoje de manhã.")
        assertEquals(listOf("5 dias"), picked())
        assertTrue("there is none to end, and Android shows the notifications", onSheet().none { it == "Encerrar a semana" || it == bandOnly })
        begin()
        assertClosed()
        assertEquals(Week(Plan(LocalDate.now(), 5, LocalTime.of(7, 0), LocalTime.of(20, 0)), reminds = true), week)
        assertEquals(listOf(title, "Dia 1 de 5", "Agora: meça três vezes", before, "Parear o medidor"), card())
        assertGone("Nenhuma medida ainda")
        assertGone("Começar")
        assertNull(asked())
    }

    @Test
    fun `it has the days and the hours that one picked`() {
        page()
        begin()
        tap("6 dias")
        tap("Manhã")
        pick(6, 30)
        tap("Noite")
        pick(21, 0)
        flip(0)
        begin()
        assertClosed()
        assertEquals(Week(Plan(LocalDate.now(), 6, LocalTime.of(6, 30), LocalTime.of(21, 0)), reminds = false), week)
        assertSees("Dia 1 de 6")
    }

    @Test
    fun `once the morning is over it begins tomorrow`() {
        clockReads(13)
        page()
        begin()
        assertOnSheet("Começa amanhã de manhã.")
        begin()
        assertEquals(LocalDate.now().plusDays(1), week?.plan?.from)
        assertEquals(listOf(title, "Começa amanhã", "Próximas medidas", "Amanhã, 07:00", "Parear o medidor"), card())
    }

    /** What is measured after noon is of no morning, for the average as for the week. */
    @Test
    fun `an hour that is of neither the morning nor the evening can't begin a week`() {
        val rule = "A manhã vai das 04:00 às 12:00, e a noite começa às 17:00."
        page()
        begin()
        assertOnSheet(rule)
        tap("Manhã")
        pick(13, 0)
        assertOnSheet("13:00")
        assertFalse("it would begin with a morning at one in the afternoon", can("Começar"))
        assertOnSheet(rule)
        tap("Manhã")
        pick(8, 0)
        assertTrue(can("Começar"))
        tap("Noite")
        pick(16, 0)
        assertFalse(can("Começar"))
        tap("Noite")
        pick(17, 0)
        begin()
        assertEquals(LocalTime.of(8, 0) to LocalTime.of(17, 0), week?.plan?.let { it.morning to it.evening })
    }

    @Test
    fun `each hour opens as it is, and stays so until another is picked`() {
        page()
        begin()
        tap("Noite")
        tap("OK")
        assertOnSheet("20:00")
        tap("Noite")
        tap("22 horas")
        tap("Cancelar")
        assertOnSheet("20:00")
        tap("Manhã")
        tap("OK")
        begin()
        assertEquals(LocalTime.of(7, 0) to LocalTime.of(20, 0), week?.plan?.let { it.morning to it.evening })
    }

    @Test
    fun `leaving the sheet keeps things as they were`() {
        page()
        begin()
        tap("6 dias")
        tap("Cancelar")
        assertClosed()
        assertNull(week)
        begun(1)
        assertSees("Dia 2 de 5")
        val under = week
        tap("Mudar")
        tap("6 dias")
        tap("Cancelar")
        assertClosed()
        assertEquals(under, week)
    }

    @Test
    fun `turning the phone keeps what was picked`() {
        page()
        begin()
        tap("6 dias")
        tap("Manhã")
        pick(6, 30)
        tap("Noite")
        pick(21, 0)
        flip(0)
        rotate()
        assertOnSheet("21:00")
        begin()
        assertEquals(Week(Plan(LocalDate.now(), 6, LocalTime.of(6, 30), LocalTime.of(21, 0)), reminds = false), week)
    }

    /** The offer may be at the end of a page of many readings, and the week goes on at its top. */
    @Test
    fun `beginning brings the week into sight`() {
        kept((1L..5L).flatMap { measured(it) })
        open(height = 800)
        go(Route.OtherAppMetric("pressure"))
        nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }
            .config[SemanticsActions.ScrollBy].action?.invoke(0f, 100_000f)
        settle(600)
        begin()
        begin()
        assertSees("Dia 1 de 5")
    }

    // --- while it goes on ---

    @Test
    fun `the card counts what is left of this morning, and then tells the next hour`() {
        clockStands()
        begun(0)
        page()
        val rest = listOf(before, "Parear o medidor")
        assertEquals(listOf(title, "Dia 1 de 5", "Agora: meça três vezes") + rest, card())
        kept(taken(0, "08:50", 126, 78))
        assertSees("Agora: faltam 2 medidas")
        assertGone("meça três vezes")
        kept(taken(0, "08:52", 126, 78))
        assertSees("Agora: falta 1 medida")
        kept(taken(0, "08:54", 126, 78))
        assertSees("Próximas medidas")
        assertEquals(listOf(title, "Dia 1 de 5", "Próximas medidas", "Hoje, 20:00", "Parear o medidor"), card())
    }

    /** Whoever measures as soon as the day begins has begun, whatever hour was chosen. */
    @Test
    fun `until its hour comes the card tells it, unless the first measurement is there`() {
        app.features.pressureWeek.keep(Week(Plan(LocalDate.now(), 5, LocalTime.of(10, 0), LocalTime.of(20, 0)), reminds = false))
        page()
        assertEquals(listOf(title, "Dia 1 de 5", "Próximas medidas", "Hoje, 10:00", "Parear o medidor"), card())
        kept(taken(0, "08:50", 126, 78))
        assertSees("Agora: faltam 2 medidas")
    }

    @Test
    fun `each day tells how much was measured of its morning and of its evening`() {
        begun(2)
        kept(measured(2, morning = 2, evening = 4) + measured(1, morning = 4, evening = 2) + measured(0, morning = 1, evening = 0))
        page()
        val today = LocalDate.now()
        assertSees("${onStrip(today.minusDays(2))}: manhã, 2 de 3; noite, 3 de 3")
        assertSees("${onStrip(today.minusDays(1))}: manhã, 3 de 3; noite, 2 de 3")
        assertSees("${onStrip(today)}: manhã, 1 de 3; noite, 0 de 3")
        assertSees("${onStrip(today.plusDays(2))}: manhã, 0 de 3; noite, 0 de 3")
        assertEquals("one stop for each of the five days", 5, texts().count { "; noite, " in it })
        assertSees("Dia 3 de 5")
    }

    @Test
    fun `what was badly taken doesn't count`() {
        begun(0)
        kept(taken(0, "08:50", 126, 78), taken(0, "08:52", 126, 78, moved = true))
        page()
        assertSees("Agora: faltam 2 medidas")
        assertSees("${onStrip(LocalDate.now())}: manhã, 1 de 3; noite, 0 de 3")
    }

    @Test
    fun `the page follows the clock while it is open`() {
        begun(0)
        kept(measured(0, evening = 0))
        page()
        assertSees("Hoje, 20:00")
        ScreenClock.millis = { System.currentTimeMillis() + Duration.ofHours(12).toMillis() }
        pass(Duration.ofMinutes(1))
        assertSees("Agora: meça três vezes")
    }

    /** The week is what the page is for while it goes on; only a very high reading comes before it. */
    @Test
    fun `the week comes first, but after the notice of a very high pressure`() {
        begun(0)
        kept(taken(0, "08:50", 126, 78))
        page()
        fun order(vararg texts: String) = written().filter { it in texts }.distinct()
        assertSees(title)
        assertEquals(listOf(title, "126/78 mmHg", "Média em casa"), order(title, "126/78 mmHg", "Média em casa"))
        kept(taken(0, "08:52", 190, 112))
        assertSees("Pressão muito alta")
        assertEquals(listOf("190/112 mmHg", "Pressão muito alta", title, "Média em casa"), order(title, "190/112 mmHg", "Pressão muito alta", "Média em casa"))
    }

    // --- the monitor ---

    @Test
    fun `the card leads to the monitor that is paired`() {
        page()
        dropScreen()
        paired(monitor)
        begun(0)
        page()
        assertComes(listOf(title, "Dia 1 de 5", "Agora: meça três vezes", before, "Ler o medidor")) { card() }
        tap("Ler o medidor")
        assertEquals(Route.Omron(OmronModel.PRESSURE), pages().last())
    }

    @Test
    fun `one that is read by itself needs nobody to go there after each measurement`() {
        page()
        dropScreen()
        alone(monitor)
        begun(0)
        page()
        assertComes(listOf(title, "Dia 1 de 5", "Agora: meça três vezes", before, byItself, "Ler o medidor")) { card() }
        tap("Ler o medidor")
        assertEquals(Route.Omron(OmronModel.PRESSURE), pages().last())
    }

    @Test
    fun `while the phone can't hear the monitor the card promises nothing`() {
        page()
        dropScreen()
        alone(monitor)
        begun(0)
        OmronInReach.radio(false)
        page()
        assertComes(listOf(title, "Dia 1 de 5", "Agora: meça três vezes", before, "Ler o medidor")) { card() }
        OmronInReach.radio(true)
        assertSees(byItself)
    }

    @Test
    fun `a monitor that has to be read once by hand isn't said to be read by itself`() {
        page()
        dropScreen()
        alone(monitor)
        begun(0)
        inReach(monitor).bond = BluetoothDevice.BOND_NONE
        press(monitor)
        assertTrue(await { reader(monitor).state.value.trouble == OmronTrouble.ASKS })
        page()
        assertComes(listOf(title, "Dia 1 de 5", "Agora: meça três vezes", before, "Ler o medidor")) { card() }
    }

    @Test
    fun `without one it leads to where it is paired`() {
        begun(0)
        page()
        tap("Parear o medidor")
        assertEquals(Route.Omron(OmronModel.PRESSURE), pages().last())
    }

    @Test
    fun `who has the readings from another app is asked for no monitor`() {
        begun(1)
        theirs(Triple(moment(1, "07:10"), 126, 78))
        page()
        assertSees("Dia 2 de 5")
        assertSees("${onStrip(LocalDate.now().minusDays(1))}: manhã, 1 de 3; noite, 0 de 3")
        assertGone("Parear o medidor")
        assertGone("Ler o medidor")
    }

    @Test
    fun `the page of a paired monitor leads here before its first reading`() {
        page()
        dropScreen()
        paired(monitor)
        open()
        go(Route.Omron(OmronModel.PRESSURE))
        assertSees("Média em casa, gráfico e semana de medidas")
        tap("Pressão arterial")
        assertEquals(Route.OtherAppMetric("pressure"), pages().last())
    }

    @Test
    fun `the page of the scale promises no week`() {
        page()
        dropScreen()
        paired(scale)
        kept(BodyReading(moment(0, "07:00"), 82.4, null, null, null, null, null, 1))
        open()
        go(Route.Omron(OmronModel.SCALE))
        assertSees("Peso")
        assertGone("semana de medidas")
    }

    // --- changing it ---

    @Test
    fun `a week under way can go on for more days or for fewer, but not for fewer than it has had`() {
        begun(4, days = 6, reminds = true)
        page()
        tap("Mudar")
        assertOnSheet("Mudar a semana")
        assertEquals(listOf("5 dias", "6 dias"), lengths())
        assertTrue("it began days ago", onSheet().none { it.startsWith("Começa") })
        tap("5 dias")
        tap("Noite")
        pick(19, 30)
        tap("Salvar")
        assertClosed()
        assertEquals(Week(Plan(LocalDate.now().minusDays(4), 5, LocalTime.of(7, 0), LocalTime.of(19, 30)), reminds = true), week)
        assertSees("Dia 5 de 5")
    }

    @Test
    fun `one that grew to seven days keeps them`() {
        begun(3, days = 7)
        page()
        tap("Mudar")
        assertEquals(listOf("4 dias", "5 dias", "6 dias", "7 dias"), lengths())
        flip(0)
        tap("Salvar")
        assertEquals(7 to true, week?.let { it.plan.days to it.reminds })
    }

    @Test
    fun `ending it early asks first, and keeps the readings`() {
        begun(1)
        kept(measured(1))
        page()
        tap("Mudar")
        tap("Encerrar a semana")
        assertOnSheet("Encerrar a semana de medidas? As medidas continuam guardadas.")
        tap("Cancelar")
        assertEquals(1L, week?.plan?.from?.until(LocalDate.now())?.days?.toLong())
        tap("Encerrar a semana")
        tap("Encerrar")
        assertClosed()
        assertNull(week)
        assertSees("6 medidas em 1 dia")
        assertEquals("the offer is back", offer, between(title, "30 dias"))
    }

    // --- its end ---

    @Test
    fun `at the end it says that there is enough for the average`() {
        begun(5)
        kept((1L..5L).flatMap { measured(it) })
        page()
        assertEquals(listOf(title, span(5, 1), "As medidas bastam para a média, que está mais abaixo."), card("Concluir"))
        assertEquals("Normal", between("Média em casa", "30 dias")[3])
        assertGone("Encerrar")
        tap("Concluir")
        assertGone("Concluir")
        assertNull(week)
        assertEquals(offer, between(title, "Como medir em casa"))
    }

    /** The average is of the seven days up to the last reading, wherever the week began. */
    @Test
    fun `what was measured in the days before the week counts as it does in the average`() {
        begun(4, days = 4)
        kept(measured(7) + measured(6) + measured(4) + measured(3) + measured(1, evening = 0))
        page()
        assertEquals("Normal", between("Média em casa", "30 dias")[3])
        assertEquals("As medidas bastam para a média, que está mais abaixo.", card("Concluir").last())
    }

    @Test
    fun `where too little was measured it offers as many more days as are missing`() {
        begun(4, days = 4, reminds = true)
        kept(measured(4) + measured(3))
        page()
        assertEquals(listOf(title, span(4, 1), "Ainda faltam medidas para dizer se a pressão é alta ou normal."), card("Medir mais 2 dias"))
        tap("Medir mais 2 dias")
        assertSees("Dia 5 de 6")
        assertEquals(Week(Plan(LocalDate.now().minusDays(4), 6, LocalTime.of(7, 0), LocalTime.of(20, 0)), reminds = true), week)
    }

    @Test
    fun `or it ends there`() {
        begun(4, days = 4)
        kept(measured(4) + measured(3))
        page()
        tap("Encerrar")
        assertGone("Encerrar")
        assertNull(week)
        assertEquals(offer, between(title, "30 dias"))
    }

    /** Only the mornings of the last seven days are worth nothing without their evenings. */
    @Test
    fun `where the missing days no longer fit it offers another week, with the hours of this one`() {
        app.features.pressureWeek.keep(Week(Plan(LocalDate.now().minusDays(4), 4, LocalTime.of(6, 30), LocalTime.of(21, 0)), reminds = false))
        kept((1L..4L).flatMap { measured(it, evening = 0) })
        page()
        assertEquals(listOf(title, span(4, 1), "Faltaram medidas, e as que faltam não cabem mais em 7 dias seguidos."), card("Começar outra"))
        tap("Começar outra")
        assertOnSheet("Começa hoje de manhã.")
        begin()
        assertEquals(Week(Plan(LocalDate.now(), 5, LocalTime.of(6, 30), LocalTime.of(21, 0)), reminds = false), week)
        assertSees("Dia 1 de 5")
    }

    @Test
    fun `a week of long ago is out of the way`() {
        begun(13)
        kept(measured(13) + measured(12))
        page()
        assertEquals(listOf("Relatório em PDF") + offer, between("Relatório em PDF", "30 dias"))
    }

    // --- the reminder ---

    /** With the notifications of the app off only the wrist would remind, if there is one: the page says so and asks. */
    @Test
    fun `without notifications it says that only the band reminds, and asks for them`() {
        notices(on = false)
        page()
        begin()
        assertOnSheet(bandOnly)
        flip(0)
        assertGone(bandOnly)
        flip(0)
        assertOnSheet(bandOnly)
        begin()
        assertClosed()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
        assertEquals("said on the card too", bandOnly, card().single { it == bandOnly })
        notices(on = true)
        leave()
        comeBack()
        assertGone(bandOnly)
        assertTrue(week!!.reminds)
    }

    @Test
    fun `beside that there is a button that asks, on the sheet as on the card`() {
        notices(on = false)
        page()
        begin()
        tap("Permitir")
        assertEquals("on the sheet", listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
        dropScreen()
        begun(0, reminds = true)
        page()
        assertNull(asked())
        tap("Permitir")
        assertEquals("on the card", listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
    }

    @Test
    fun `a week without reminders asks for no notifications`() {
        notices(on = false)
        page()
        begin()
        flip(0)
        begin()
        assertClosed()
        assertSees("Dia 1 de 5")
        assertNull(asked())
        assertGone(bandOnly)
    }
}
