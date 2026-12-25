package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.ui.nav.Route
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The days somebody works and the days they have off: kept in the app, taken to the band, and followed by its alarms. */
class DaysOffScreenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val today = LocalDate.now()
    private val bothYears = setOf(today.year, today.year + 1)

    private fun openWithBand() {
        open()
        band.connect()
        settle(1500)
    }

    /** The coming days marked as worked, or as off, whatever weekday they are. */
    private fun mark(works: Boolean) =
        DaysOffStore.save(app, DaysOffStore.Own("now", "", MarkedDays(today, today.plusDays(3), works, everyYear = false)))

    @Test
    fun `the band asks for the days off of the year, and gets them only once the user wants that`() {
        openWithBand()
        band.askForDaysOff()
        settle(1000)
        assertFalse("nobody asked for it: ${band.commands}", "17/6" in band.commands)
        DaysOffStore.setOnBand(app, true)
        assertTrue("${band.commands}", await { band.daysOff.years.keys == bothYears })
        val before = band.commands.count { it == "17/6" }
        band.askForDaysOff()
        assertTrue("its question is answered", await { band.commands.count { it == "17/6" } == before + 2 })
    }

    @Test
    fun `the next alarm in Hoje and in Controle goes by the days off that the band has`() {
        val now = LocalDateTime.now()
        val first = now.plusMinutes(60)
        val second = now.plusMinutes(90)
        fun clock(at: LocalDateTime) = "%02d:%02d".format(at.hour, at.minute)
        band.alarms.clear()
        band.alarms += 1 to Fields().message(2, SimulatedBand.time(first.hour, first.minute)).int(3, WORKING_DAYS).bool(5, true).int(7, 2).encode()
        band.alarms += 2 to SimulatedBand.alarm(second.hour, second.minute, on = true)
        mark(works = true)
        DaysOffStore.setOnBand(app, true)
        openWithBand()
        assertSees(clock(first))
        tap("Controle")
        assertSees(clock(first))
        mark(works = false)
        assertSees(clock(second))
        assertGone(clock(first))
        tap("Hoje")
        assertSees(clock(second))
        assertGone(clock(first))
    }

    @Test
    fun `an alarm for the days one works, made in the app, tells the band which days are off`() {
        openWithBand()
        // Off until the fourth day from now, and at work on that one, whatever weekdays they are.
        mark(works = false)
        val back = today.plusDays(4)
        DaysOffStore.save(app, DaysOffStore.Own("back", "", MarkedDays(back, back, works = true, everyYear = false)))
        go(Route.Alarms)
        tap("Novo alarme")
        tap("OK")
        assertFalse("not chosen yet", sees("feriados"))
        tap("Dias de trabalho")
        assertSees("fica quieto nos feriados")
        assertSees("Dias da sem.")
        assertSees("em teste")
        tap("Salvar na pulseira")
        assertSees("Alarme salvo na pulseira")
        assertEquals(WORKING_DAYS, band.alarmRepeat(band.alarms.last().first).first)
        assertTrue(await { band.daysOff.years.keys == bothYears })
        assertFalse(band.daysOff.works(today))
        assertTrue(band.daysOff.works(back))
        val card = "07:00 Dias de trabalho Próximo toque:"
        assertTrue("${texts()}", await { texts().any { it.startsWith(card) && "${back.dayOfMonth} de" in it } })
        assertFalse(sees("Toca em feriado"))
    }

    @Test
    fun `an alarm for the days off is another repeat`() {
        openWithBand()
        go(Route.Alarms)
        tap("06:30 Todos os dias")
        tap("Dias de folga")
        assertSees("Toca nos seus dias livres, nos feriados")
        assertSees("Finais de semana")
        tap("Salvar na pulseira")
        assertSees("Alarme salvo na pulseira")
        assertEquals(DAYS_OFF, band.alarmRepeat(band.alarmAt(6, 30)!!).first)
        assertTrue(await { band.daysOff.years.keys == bothYears })
        assertSees("06:30 Dias de folga")
    }

    @Test
    fun `the days shown for such an alarm are those of one's own week, and touching one makes it an alarm for certain days`() {
        WorkWeekStore.change(app) { setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY) }
        openWithBand()
        go(Route.Alarms)
        tap("06:30 Todos os dias")
        tap("Dias de trabalho")
        assertEquals(listOf("terça-feira", "quarta-feira", "quinta-feira", "sexta-feira", "sábado"), chosenDays())
        tap("Dias de folga")
        assertEquals(listOf("segunda-feira", "domingo"), chosenDays())
        tap("sábado")
        assertEquals(listOf("segunda-feira", "sábado", "domingo"), chosenDays())
        tap("Salvar na pulseira")
        assertSees("Alarme salvo na pulseira")
        assertEquals("Monday, Saturday and Sunday", 5 to 0b1100001, band.alarmRepeat(band.alarmAt(6, 30)!!))
        assertFalse("${band.commands}", "17/6" in band.commands)
    }

    @Test
    fun `turned off in its screen, the band goes back to its plain week and the alarm says that it rings on holidays`() {
        DaysOffStore.setOnBand(app, true)
        band.alarms.clear()
        band.alarms += 1 to Fields().message(2, SimulatedBand.time(6, 30)).int(3, WORKING_DAYS).bool(5, true).int(7, 2).encode()
        band.alarms += 2 to Fields().message(2, SimulatedBand.time(9, 0)).int(3, DAYS_OFF).bool(5, true).int(7, 2).encode()
        openWithBand()
        go(Route.Alarms)
        assertSees("Próximo toque")
        assertGone("Toca em feriado")
        assertGone("Não toca em feriado")
        tap("Feriados e folgas")
        assertSees("A pulseira aceitou ${today.year} e ${today.year + 1}")
        assertFalse(band.daysOff.works(holiday.second))
        flip(0)
        assertSees("toca também em feriado")
        assertTrue(await { band.daysOff.works(holiday.second) })
        back()
        assertSees("06:30 Dias de trabalho Toca em feriado")
        assertSees("09:00 Dias de folga Não toca em feriado")
        tap("06:30 Dias de trabalho")
        assertSees("de segunda a sexta, mesmo em feriado")
    }

    @Test
    fun `a holiday one works leaves the list, and an optional day off joins it`() {
        openDaysOff(onBand = true)
        assertTrue(await { band.daysOff.years.keys == bothYears && !band.daysOff.works(holiday.second) })
        tap(holiday.first)
        assertTrue(await { band.daysOff.works(holiday.second) })
        assertFalse("kept out of the way", sees("Corpus Christi"))
        val corpusChristi = BrazilHoliday.CORPUS_CHRISTI.date(today.year + 1)
        assertTrue(band.daysOff.works(corpusChristi))
        tap("Pontos facultativos Nenhum marcado como folga")
        tap("Corpus Christi")
        assertTrue(await { !band.daysOff.works(corpusChristi) })
        assertSees("Pontos facultativos Corpus Christi")
    }

    @Test
    fun `the holiday that comes next is on top`() {
        openDaysOff(onBand = false)
        assertSees("Feriados nacionais")
        val next = listOf("Ano-Novo" to (1 to 1), "Tiradentes" to (4 to 21), "Natal" to (12 to 25)).sortedBy { (_, day) ->
            listOf(today.year, today.year + 1).map { LocalDate.of(it, day.first, day.second) }.first { it >= today }
        }.map { it.first }
        assertEquals(next, written().filter { it in next })
    }

    @Test
    fun `without the band it says what will happen when it is back`() {
        openDaysOff(onBand = true)
        assertSees("A pulseira aceitou")
        band.disconnect()
        settle(1000)
        tap("Dia do Trabalho")
        assertSees("Vai para a pulseira assim que ela estiver por perto")
        flip(0)
        assertSees("Sai da pulseira assim que ela estiver por perto")
        band.connect()
        assertSees("Desligado: a pulseira segue de segunda a sexta")
        assertTrue(band.daysOff.works(holiday.second))
    }

    @Test
    fun `until a band has said that it takes them nothing is promised, and one that doesn't gets nothing`() {
        band.alarmsByDaysOff = false
        open()
        go(Route.DaysOff)
        assertSees("Desligado")
        flip(0)
        assertSees("Conecte a pulseira para ela dizer se aceita a lista")
        flip(0)
        band.connect()
        assertSees("Esta pulseira não tem alarme que siga feriados")
        assertTrue(nodes().first { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }.config.contains(SemanticsProperties.Disabled))
        assertFalse("${band.commands}", "17/6" in band.commands)
    }

    @Test
    fun `who works on Saturdays says so here too`() {
        openDaysOff(onBand = true)
        // Never a holiday, and Carnival is no Saturday.
        val saturday = LocalDate.of(today.year + 1, 3, 1).with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
        assertTrue(await { band.daysOff.years.keys == bothYears })
        assertFalse(band.daysOff.works(saturday))
        tap("Seus dias livres")
        tap("Sábado")
        assertTrue(await { band.daysOff.works(saturday) })
    }

    @Test
    fun `a band that turns the list down is told, and can be asked again`() {
        openDaysOff(onBand = false)
        band.writes = Answers.NO
        flip(0)
        assertSees("A pulseira recusou a lista")
        band.writes = Answers.YES
        tap("Tentar de novo")
        assertSees("A pulseira aceitou")
        assertGone("Tentar de novo")
    }

    @Test
    fun `a band whose alarms don't go by days off isn't offered them`() {
        band.alarmsByDaysOff = false
        openWithBand()
        go(Route.Alarms)
        tap("06:30 Todos os dias")
        assertSees("Personalizado")
        assertFalse(sees("Dias de trabalho"))
        tap("Cancelar")
        assertFalse(sees("Feriados e folgas"))
        back()
        tap("Controle")
        type("Buscar qualquer ajuste", "feriado")
        assertSees("Feriados e folgas")
        assertSees("Até agora, sua pulseira não ofereceu este ajuste")
    }

    @Test
    fun `found in Controle, tested by the first yes, and told in the history`() {
        openWithBand()
        tap("Controle")
        type("Buscar qualquer ajuste", "feriado")
        assertSees("Feriados e folgas em teste")
        tap("Feriados e folgas")
        assertSees("Mandar para a pulseira")
        assertSees("em teste")
        assertFalse(sees("No primeiro feriado"))
        flip(0)
        assertSees("A pulseira aceitou")
        assertSees("No primeiro feriado, confira se o alarme ficou quieto")
        assertGone("em teste")
        go(Route.ControlHistory)
        assertSees("Feriados e folgas")
        assertSees("Salvo")
    }

    @Test
    fun `dates of one's own are added, moved and taken away`() {
        openDaysOff(onBand = true)
        val (monday, tuesday, wednesday, thursday) = week
        assertTrue(await { band.daysOff.years.keys == bothYears && week.take(5).all(band.daysOff::works) })
        tap("Adicionar datas")
        type("Nome (opcional)", "Viagem ")
        pick("De ", tuesday)
        pick("Até ", thursday) { assertTrue("an end before the start", inCalendar(monday).config.contains(SemanticsProperties.Disabled)) }
        tap("Salvar")
        assertTrue(await { listOf(tuesday, wednesday, thursday).none(band.daysOff::works) })
        assertTrue(band.daysOff.works(monday))
        assertEquals(listOf("Viagem"), DaysOffStore.own(app).map { it.name })

        tap("Viagem")
        assertSees("Editar datas")
        assertTrue("nothing to save yet", find("Salvar") { it.config.getOrNull(SemanticsActions.OnClick) != null }.config.contains(SemanticsProperties.Disabled))
        // The same three days, from another start.
        pick("De ", monday)
        tap("Salvar")
        assertTrue(await { band.daysOff.works(thursday) })
        assertTrue(listOf(monday, tuesday, wednesday).none(band.daysOff::works))

        tap("Viagem")
        tap("Excluir")
        assertSees("Excluir estas datas?")
        tap("Excluir")
        assertGone("Viagem")
        assertTrue(await { band.daysOff.works(monday) })
        assertSees("Férias, feriado da sua cidade")
    }

    @Test
    fun `a Saturday at work is a working day, and without a name it is called that`() {
        openDaysOff(onBand = true)
        val saturday = week.last()
        assertTrue(await { band.daysOff.years.keys == bothYears && !band.daysOff.works(saturday) })
        tap("Adicionar datas")
        tap("Dia de trabalho")
        pick("De ", saturday)
        flip(0)
        tap("Salvar")
        assertTrue(await { band.daysOff.works(saturday) })
        val row = texts().first { it.startsWith("Dia de trabalho ") }
        assertTrue(row, Regex("Dia de trabalho sáb\\., ${saturday.dayOfMonth} de \\w+\\.( de \\d+)? · todo ano").matches(row))
    }

    @Test
    fun `the dates that come first are on top, and those that are over say so`() {
        fun save(name: String, from: LocalDate) = DaysOffStore.save(app, DaysOffStore.Own(name, name, MarkedDays(from, from.plusDays(1), works = false, everyYear = false)))
        save("Recesso", today.minusDays(9))
        save("Viagem", today.plusDays(9))
        save("Mudança", today.plusDays(3))
        openDaysOff(onBand = false)
        assertSees("já passou")
        val rows = texts().filter { "Folga · " in it }
        assertEquals("$rows", listOf("Mudança", "Viagem", "Recesso"), rows.map { it.substringBefore(" Folga") })
        assertEquals(listOf(false, false, true), rows.map { it.endsWith("já passou") })
    }

    @Test
    fun `what is being chosen is still there after the phone is turned, and after a look at the holidays`() {
        openDaysOff(onBand = false)
        tap("Adicionar datas")
        type("Nome (opcional)", "Viagem")
        pick("De ", week.last())
        tap("Dia de trabalho")
        val from = texts().first { it.startsWith("De ") }
        rotate()
        assertSees("Novas datas")
        assertSees("Viagem")
        assertTrue(chosen("Dia de trabalho"))
        assertTrue(from, sees(from))
        tap("Cancelar")
        back()

        tap("Novo alarme")
        tap("OK")
        tap("Dias de folga")
        tap("Ver feriados e folgas")
        assertSees("Feriados nacionais")
        back()
        assertSees("07:00")
        assertTrue(chosen("Dias de folga"))
        tap("Salvar na pulseira")
        assertTrue(await { band.alarmAt(7, 0)?.let { band.alarmRepeat(it).first } == DAYS_OFF })
    }

    private fun openDaysOff(onBand: Boolean) {
        DaysOffStore.setOnBand(app, onBand)
        openWithBand()
        go(Route.Alarms)
        tap("Feriados e folgas")
    }

    /** A national holiday of next year that isn't on a weekend, so that a plain week works on it. */
    private val holiday = listOf(
        "Ano-Novo" to LocalDate.of(today.year + 1, 1, 1), "Tiradentes" to LocalDate.of(today.year + 1, 4, 21), "Dia do Trabalho" to LocalDate.of(today.year + 1, 5, 1),
    ).first { it.second.dayOfWeek < DayOfWeek.SATURDAY }

    /** Monday to Saturday of the first week from next month on that has no holiday, not even an optional one. */
    private val week: List<LocalDate> = generateSequence(today.plusMonths(1).withDayOfMonth(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))) { it.plusWeeks(1) }
        .map { monday -> (0L..5L).map(monday::plusDays) }
        .first { days -> days.first().month == days.last().month && BrazilHoliday.entries.none { it.date(days.first().year) in days } }

    /** Chooses [date] in the calendar that the field called [field] opens; [look] at it before. */
    private fun pick(field: String, date: LocalDate, look: () -> Unit = {}) {
        tap(field)
        assertSees("Mudar para o próximo mês")
        repeat(3) { if (texts().none(called(date))) tap("Mudar para o próximo mês") }
        look()
        inCalendar(date).config[SemanticsActions.OnClick].action?.invoke()
        settle(400)
        tap("OK")
    }

    private fun inCalendar(date: LocalDate) = nodes().first { called(date)(words(it)) }

    private fun called(date: LocalDate): (String) -> Boolean {
        val day = date.format(DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("pt-BR")))
        return { it.endsWith(", $day") }
    }

    private fun chosen(chip: String) = nodes().first { words(it) == chip && it.config.getOrNull(SemanticsProperties.Selected) != null }.config[SemanticsProperties.Selected]

    private fun chosenDays() = DayOfWeek.entries.map { it.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("pt-BR")) }.filter { day ->
        nodes().single { words(it).endsWith(" $day") }.config.getOrNull(SemanticsProperties.Selected) == true
    }

    private companion object {
        /** How an alarm for working days, and one for days off, repeat in the band's own numbers. */
        const val WORKING_DAYS = 2
        const val DAYS_OFF = 3
    }
}
