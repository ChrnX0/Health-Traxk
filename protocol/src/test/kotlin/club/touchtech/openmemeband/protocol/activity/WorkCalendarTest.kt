package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.HolidayYear
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkCalendarTest {
    private fun d(text: String): LocalDate = LocalDate.parse(text)

    private val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    private val national = BrazilHoliday.entries.filter { it.national }.toSet()

    private fun off(from: String, to: String = from, everyYear: Boolean = false) = MarkedDays(d(from), d(to), works = false, everyYear)
    private fun work(from: String, to: String = from) = MarkedDays(d(from), d(to), works = true, everyYear = false)

    @Test
    fun `the national holidays are the ten of the federal ordinance for 2026`() {
        // Portaria MGI 11.460/2025.
        val ordinance = listOf(
            "2026-01-01", "2026-04-03", "2026-04-21", "2026-05-01", "2026-09-07",
            "2026-10-12", "2026-11-02", "2026-11-15", "2026-11-20", "2026-12-25",
        )
        assertEquals(ordinance, national.map { it.date(2026).toString() }.sorted())
    }

    @Test
    fun `the days many people have off without a law are apart from them`() {
        // The same ordinance names all six as optional.
        val optional = listOf("2026-02-16", "2026-02-17", "2026-02-18", "2026-06-04", "2026-12-24", "2026-12-31")
        assertEquals(optional, BrazilHoliday.entries.filter { !it.national }.map { it.date(2026).toString() }.sorted())
    }

    @Test
    fun `the ones that move follow Easter`() {
        val goodFridays = mapOf(2024 to "2024-03-29", 2025 to "2025-04-18", 2027 to "2027-03-26", 2028 to "2028-04-14", 2038 to "2038-04-23")
        goodFridays.forEach { (year, date) -> assertEquals(d(date), BrazilHoliday.GOOD_FRIDAY.date(year)) }
        assertEquals(d("2027-02-08"), BrazilHoliday.CARNIVAL_MONDAY.date(2027))
        assertEquals(d("2027-02-09"), BrazilHoliday.CARNIVAL_TUESDAY.date(2027))
        assertEquals(d("2027-05-27"), BrazilHoliday.CORPUS_CHRISTI.date(2027))
    }

    @Test
    fun `the week alone says nothing new to the band`() {
        val years = WorkCalendar(weekend).years(d("2026-12-23"))
        assertEquals(listOf(HolidayYear(2026, emptyList(), emptyList()), HolidayYear(2027, emptyList(), emptyList())), years)
    }

    @Test
    fun `a holiday on a weekday is a day off, and one on a weekend was one already`() {
        val year = WorkCalendar(weekend, national).years(d("2026-12-23")).first()
        assertEquals(9, year.off.size, "the ordinance says nine of the ten are on weekdays")
        assertFalse(d("2026-11-15") in year.off, "a Sunday")
        assertEquals(emptyList(), year.worked)
    }

    @Test
    fun `whoever works on Saturdays has them as working days, except for a holiday`() {
        val calendar = WorkCalendar(setOf(DayOfWeek.SUNDAY), national)
        val year = calendar.years(d("2027-01-01")).first()
        assertEquals(49, year.worked.size, "52 Saturdays without the 1st of May, the 20th of November and Christmas")
        assertTrue(year.worked.all { it.dayOfWeek == DayOfWeek.SATURDAY })
        assertFalse(calendar.works(d("2027-05-01")))
        assertTrue(calendar.works(d("2027-05-08")))
    }

    @Test
    fun `whoever is off on Mondays has them as days off`() {
        val year = WorkCalendar(setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY)).years(d("2026-01-01")).first()
        assertEquals(52, year.off.size)
        assertTrue(year.off.all { it.dayOfWeek == DayOfWeek.MONDAY })
        assertEquals(52, year.worked.size)
    }

    @Test
    fun `days off that were marked count from the first to the last`() {
        val calendar = WorkCalendar(weekend, marked = listOf(off("2027-01-04", "2027-01-15")))
        assertTrue(calendar.works(d("2027-01-01")))
        assertFalse(calendar.works(d("2027-01-04")))
        assertFalse(calendar.works(d("2027-01-15")))
        assertTrue(calendar.works(d("2027-01-18")))
    }

    @Test
    fun `a working day that was marked wins over the holiday, the days off and the weekend`() {
        val calendar = WorkCalendar(weekend, national, listOf(work("2026-11-20"), off("2026-12-21", "2026-12-31"), work("2026-12-26"), work("2026-12-28")))
        listOf("2026-11-20", "2026-12-26", "2026-12-28").forEach { assertTrue(calendar.works(d(it)), it) }
        listOf("2026-12-24", "2026-12-25", "2026-12-27").forEach { assertFalse(calendar.works(d(it)), it) }
        val year = calendar.years(d("2026-12-23")).first()
        assertTrue(d("2026-12-26") in year.worked)
        assertFalse(d("2026-12-28") in year.off)
    }

    @Test
    fun `what comes back every year counts from its first time on, also across New Year`() {
        val calendar = WorkCalendar(weekend, marked = listOf(off("2026-07-09", everyYear = true), off("2026-12-22", "2027-01-05", everyYear = true)))
        assertTrue(calendar.works(d("2025-07-09")), "before its first time")
        assertFalse(calendar.works(d("2026-07-09")))
        assertFalse(calendar.works(d("2030-07-09")))
        assertTrue(calendar.works(d("2026-01-05")), "before its first time")
        assertFalse(calendar.works(d("2027-12-22")))
        assertFalse(calendar.works(d("2028-01-05")))
        assertTrue(calendar.works(d("2028-01-06")))
    }

    @Test
    fun `the 29th of February comes back on the 28th`() {
        val calendar = WorkCalendar(weekend, marked = listOf(off("2028-02-29", everyYear = true)))
        assertFalse(calendar.works(d("2030-02-28")))
        assertTrue(calendar.works(d("2030-03-01")))
        assertTrue(calendar.works(d("2036-02-28")), "a leap year has its own 29th")
        assertFalse(calendar.works(d("2036-02-29")))
    }

    @Test
    fun `the next of the marked days, until they are over`() {
        val vacation = off("2027-01-11", "2027-01-30")
        assertEquals(d("2027-01-11"), vacation.next(d("2026-12-23")))
        assertEquals(d("2027-01-20"), vacation.next(d("2027-01-20")))
        assertEquals(null, vacation.next(d("2027-01-31")))
        val city = off("2026-01-25", everyYear = true)
        assertEquals(d("2027-01-25"), city.next(d("2026-12-23")))
        assertEquals(d("2026-01-25"), city.next(d("2025-03-01")), "not before its first time")
        val recess = off("2026-12-22", "2027-01-05", everyYear = true)
        assertEquals(d("2028-01-03"), recess.next(d("2028-01-03")), "it goes over New Year")
        assertEquals(d("2028-12-22"), recess.next(d("2028-01-06")))
    }

    @Test
    fun `days can't end before they start`() {
        assertFailsWith<IllegalArgumentException> { off("2027-01-15", "2027-01-04") }
    }
}
