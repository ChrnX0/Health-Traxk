package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The holidays somebody keeps and the days they marked themselves. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], qualifiers = "pt-rBR")
class DaysOffStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private val vacation = DaysOffStore.Own("v", "Férias", MarkedDays(LocalDate.of(2027, 1, 11), LocalDate.of(2027, 1, 30), works = false, everyYear = false))
    private val birthday = DaysOffStore.Own("a", "Aniversário da cidade", MarkedDays(LocalDate.of(2027, 1, 9), LocalDate.of(2027, 1, 9), works = false, everyYear = true))
    private val saturday = DaysOffStore.Own("s", "", MarkedDays(LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 19), works = true, everyYear = false))

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `in Brazil the national holidays are days off until the user says otherwise`() {
        val national = BrazilHoliday.entries.filter { it.national }.toSet()
        assertEquals(national, DaysOffStore.holidays(context))
        DaysOffStore.setHoliday(context, BrazilHoliday.CARNIVAL_TUESDAY, off = true)
        DaysOffStore.setHoliday(context, BrazilHoliday.TIRADENTES, off = false)
        assertEquals(national + BrazilHoliday.CARNIVAL_TUESDAY - BrazilHoliday.TIRADENTES, DaysOffStore.holidays(context))
        DaysOffStore.setHoliday(context, BrazilHoliday.TIRADENTES, off = true)
        assertEquals(national + BrazilHoliday.CARNIVAL_TUESDAY, DaysOffStore.holidays(context))
    }

    @Test
    @Config(qualifiers = "pt-rPT")
    fun `on a phone from another country none is a day off until it is chosen`() {
        assertEquals(emptySet<BrazilHoliday>(), DaysOffStore.holidays(context))
        DaysOffStore.setHoliday(context, BrazilHoliday.CHRISTMAS, off = true)
        assertEquals(setOf(BrazilHoliday.CHRISTMAS), DaysOffStore.holidays(context))
    }

    @Test
    fun `days of one's own come back in order, change and go`() {
        listOf(vacation, saturday, birthday).forEach { DaysOffStore.save(context, it) }
        assertEquals(listOf(saturday, birthday, vacation), DaysOffStore.own(context))
        val longer = vacation.copy(name = "Férias de janeiro", days = vacation.days.copy(to = LocalDate.of(2027, 2, 5)))
        DaysOffStore.save(context, longer)
        DaysOffStore.delete(context, "a")
        assertEquals(listOf(saturday, longer), DaysOffStore.own(context))
    }

    @Test
    fun `an entry that makes no sense is left out and the others stay`() {
        File(context.filesDir, "days_off.json").writeText(
            """{"holidays":{"CHRISTMAS":false,"NO_SUCH_DAY":true},"own":[{"id":"x","name":"","from":20500,"to":20400,"works":false,"yearly":false},
            {"id":"v","name":"Férias","from":20829,"to":20848,"works":false,"yearly":false},{"name":"sem id"}]}""",
        )
        assertEquals(listOf(vacation), DaysOffStore.own(context))
        assertEquals(BrazilHoliday.entries.filter { it.national && it != BrazilHoliday.CHRISTMAS }.toSet(), DaysOffStore.holidays(context))
    }

    @Test
    fun `who works when is the week, the holidays and the days marked`() {
        WorkWeekStore.change(context) { setOf(DayOfWeek.SUNDAY) }
        DaysOffStore.setHoliday(context, BrazilHoliday.CHRISTMAS, off = false)
        DaysOffStore.save(context, vacation)
        val kept = BrazilHoliday.entries.filter { it.national && it != BrazilHoliday.CHRISTMAS }.toSet()
        assertEquals(WorkCalendar(setOf(DayOfWeek.SUNDAY), kept, listOf(vacation.days)), DaysOffStore.calendar(context))
    }

    @Test
    fun `the band follows only once it is told to, and choosing such an alarm is telling it unless the user already said no`() {
        assertFalse(DaysOffStore.onBand(context))
        DaysOffStore.wanted(context)
        assertTrue(DaysOffStore.onBand(context))
        DaysOffStore.setOnBand(context, false)
        DaysOffStore.wanted(context)
        assertFalse(DaysOffStore.onBand(context))
        DaysOffStore.setOnBand(context, true)
        assertTrue(DaysOffStore.onBand(context))
    }
}
