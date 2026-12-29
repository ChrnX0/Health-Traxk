package club.touchtech.openmemeband.protocol.ask

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskCalendarTest {
    private fun day(text: String) = LocalDate.parse(text)
    private fun on(today: String, first: DayOfWeek = DayOfWeek.SUNDAY) = Calendar(AskNow(day(today), first))
    private fun Period?.days() = this?.let { "${it.first}..${it.last}" }

    @Test
    fun `a week begins where the user's weeks begin`() {
        // A Wednesday.
        assertEquals("2026-12-13..2026-12-16", on("2026-12-16").one(Grain.WEEK).days())
        assertEquals("2026-12-14..2026-12-16", on("2026-12-16", DayOfWeek.MONDAY).one(Grain.WEEK).days())
        assertEquals("2026-12-06..2026-12-12", on("2026-12-16").one(Grain.WEEK, back = 1).days())
        // On its first day a week holds that day alone.
        assertEquals("2026-12-13..2026-12-13", on("2026-12-13").one(Grain.WEEK).days())
        assertEquals("2026-12-07..2026-12-13", on("2026-12-13", DayOfWeek.MONDAY).one(Grain.WEEK).days())
    }

    @Test
    fun `the month before is whole wherever this one stands`() {
        assertEquals("2026-02-01..2026-02-28", on("2026-03-31").one(Grain.MONTH, back = 1).days())
        assertEquals("2025-12-01..2025-12-31", on("2026-01-01").one(Grain.MONTH, back = 1).days())
        assertEquals("2028-02-01..2028-02-29", on("2028-03-01").one(Grain.MONTH, back = 1).days())
    }

    @Test
    fun `a month by its name is the last one that has begun`() {
        assertEquals("2026-12-01..2026-12-16", on("2026-12-16").month(12).days())
        assertEquals("2026-11-01..2026-11-30", on("2026-12-16").month(11).days())
        assertEquals("2025-12-01..2025-12-31", on("2026-11-30").month(12).days())
        assertNull(on("2026-11-30").month(12, 2026))
    }

    @Test
    fun `a date is the last one of it that has come`() {
        assertEquals(day("2026-12-16"), on("2026-12-16").date(16, 12))
        assertEquals(day("2025-12-17"), on("2026-12-16").date(17, 12))
        // The 31st of whichever month before has one.
        assertEquals(day("2026-10-31"), on("2026-12-01").date(31))
        assertEquals(day("2024-02-29"), on("2026-12-16").date(29, 2))
        assertNull(on("2026-12-16").date(30, 2))
        assertNull(on("2026-12-16").date(0, 5))
        assertNull(on("2026-12-16").date(5, 13))
    }

    @Test
    fun `a weekday is the last one before today`() {
        assertEquals(day("2026-12-09"), on("2026-12-16").weekday(DayOfWeek.WEDNESDAY))
        assertEquals(day("2026-12-15"), on("2026-12-16").weekday(DayOfWeek.TUESDAY))
        assertEquals(day("2026-12-10"), on("2026-12-16").weekday(DayOfWeek.THURSDAY))
    }

    @Test
    fun `a weekend is the one that has begun`() {
        assertEquals("2026-12-12..2026-12-13", on("2026-12-16").weekend().days())
        assertEquals("2026-12-19..2026-12-19", on("2026-12-19").weekend().days())
        assertEquals("2026-12-19..2026-12-20", on("2026-12-20").weekend().days())
    }

    @Test
    fun `a month ago is around that date, and never a day that no month has`() {
        assertEquals("2026-02-21..2026-03-07", on("2026-03-31").ago(1, Grain.MONTH).days())
        assertEquals("2025-12-02..2025-12-30", on("2026-12-16").ago(1, Grain.YEAR).days())
        assertEquals("2026-12-14..2026-12-14", on("2026-12-16").ago(2, Grain.DAY).days())
    }

    @Test
    fun `what came before is of the same kind and as long`() {
        val calendar = on("2026-12-16")
        assertEquals("2026-11-01..2026-11-30", calendar.before(calendar.one(Grain.MONTH)).days())
        assertEquals("2026-12-06..2026-12-12", calendar.before(calendar.one(Grain.WEEK)).days())
        assertEquals("2026-12-03..2026-12-09", calendar.before(assertNotNull(calendar.last(7, Grain.DAY))).days())
        assertNull(calendar.before(Period(null, day("2026-12-16"))))
    }

    @Test
    fun `no time ends before it begins or goes beyond today, whatever the day`() {
        var today = day("2027-12-20")
        while (today < day("2028-03-05")) {
            for (first in listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.SATURDAY)) {
                val calendar = Calendar(AskNow(today, first))
                val all = Grain.entries.filter { it <= Grain.YEAR }.flatMap { grain ->
                    listOf(calendar.one(grain), calendar.one(grain, 1), calendar.last(1, grain), calendar.last(3, grain), calendar.ago(1, grain), calendar.before(calendar.one(grain)))
                } + (1..12).flatMap { listOf(calendar.month(it), calendar.month(it, 2027)) } + (1..4).map { calendar.part(3, it) } + listOf(calendar.weekend(), calendar.weekend(2), calendar.year(2028))
                for (period in all.filterNotNull()) {
                    assertTrue(period.last <= today, "$today: ${period.days()}")
                    assertTrue(assertNotNull(period.first) <= period.last, "$today: ${period.days()}")
                }
            }
            today = today.plusDays(1)
        }
    }
}
