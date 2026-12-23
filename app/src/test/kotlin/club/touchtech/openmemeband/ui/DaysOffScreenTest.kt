package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.ui.nav.Route
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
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
        assertEquals(DAYS_OFF, band.alarmRepeat(1).first)
        assertTrue(await { band.daysOff.years.keys == bothYears })
        assertSees("06:30 Dias de folga")
    }

    @Test
    fun `the days shown for such an alarm are those of one's own week, and touching one makes it an alarm for certain days`() {
        WorkWeekStore.setFree(app, setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY))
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
        assertEquals("Monday, Saturday and Sunday", 5 to 0b1100001, band.alarmRepeat(1))
        assertFalse("${band.commands}", "17/6" in band.commands)
    }

    private fun chosenDays() = DayOfWeek.entries.map { it.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("pt-BR")) }.filter { day ->
        nodes().single { words(it).endsWith(" $day") }.config.getOrNull(SemanticsProperties.Selected) == true
    }

    private companion object {
        /** How an alarm for working days, and one for days off, repeat in the band's own numbers. */
        const val WORKING_DAYS = 2
        const val DAYS_OFF = 3
    }
}
