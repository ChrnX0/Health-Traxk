package club.touchtech.openmemeband.health

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** What the PDF of the nights says. How a report falls on its pages is in [ReportPagesTest]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "pt-rBR")
class SleepPdfReportTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore

    @Before
    fun open() {
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    /** Eight hours from 23:00 of the day before [date], seven of them asleep, where the phone is or in another time zone. */
    private fun night(date: LocalDate, away: ZoneOffset? = null): HealthStore.Sleep {
        val evening = date.minusDays(1).atTime(23, 0)
        val offset = away ?: ZoneId.systemDefault().rules.getOffset(evening)
        val start = evening.toEpochSecond(offset)
        return HealthStore.Sleep(start, start + 8 * 3_600, offset.totalSeconds, 90, 240, 90, 60, 82, 57, 96, nap = false)
    }

    private fun report(vararg nights: Pair<LocalDate, HealthStore.Sleep?>) =
        SleepPdfReport.report(context, store, nights.map { (date, night) -> date to night?.let { listOf(it).byDay(ZoneOffset.UTC).single() } })

    /** With common spaces, to compare. */
    private fun plain(text: String) = text.replace('\u00a0', ' ')

    private val monday = LocalDate.of(2026, 12, 21)
    private val tuesday = monday.plusDays(1)

    @Test
    fun `each night asked for has a part of its own, the first one first`() {
        val report = report(tuesday to night(tuesday), monday to null)
        assertEquals("Health-Traxk | Relatório de sono", report.title)
        assertEquals("21 de dez. de 2026 a 22 de dez. de 2026", plain(report.period))
        assertEquals("Noites registradas em 1 de 2 dias", plain(report.about.first()))
        assertEquals(listOf("21 de dez. de 2026", "22 de dez. de 2026"), report.parts.map { plain(it.title) })
        assertEquals("a night with no record says so", listOf("Sem registro de sono."), report.parts.first().lines.map { it.text })
    }

    @Test
    fun `each thing said of a night is a line of its own`() {
        val said = report(monday to night(monday)).parts.single().lines.map { plain(it.text) }
        assertFalse("$said", said.any { '\n' in it })
        assertTrue("$said", said.containsAll(listOf("Na cama das 23:00 às 07:00", "Frequência cardíaca, média: 57 bpm", "Oxigênio no sangue, média: 96%")))
        assertTrue("$said", said.any { "7h" in it })
    }

    @Test
    fun `a night slept in another time zone keeps its own hours and says so`() {
        val said = report(monday to night(monday, away = ZoneOffset.ofHours(9))).parts.single().lines.map { plain(it.text) }
        assertTrue("$said", "Na cama das 23:00 às 07:00, no horário de onde você estava" in said)
    }

    /** One night fits on a page, so there is no need to look for the rest of it on another. */
    @Test
    fun `a night is kept whole`() {
        val nights = report(monday to night(monday), tuesday to night(tuesday)).parts
        assertEquals(listOf(true, true), nights.map { it.whole })
    }

    @Test
    fun `a report of one night has its date alone`() {
        assertEquals("21 de dez. de 2026", plain(report(monday to night(monday)).period))
    }
}
