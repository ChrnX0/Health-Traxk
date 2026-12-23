package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HolidayCalendarTest {
    private fun d(text: String): LocalDate = LocalDate.parse(text)

    private val christmas = d("2026-12-25") // a Friday
    private val saturday = d("2026-12-19")

    private fun plainWeek(date: LocalDate) = date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    /** The year, the days off and the days worked of a 17/6. */
    private fun sent(year: HolidayYear): Triple<Int?, List<String>, List<String>> {
        val command = ProtoMessage.parse(HolidayCalendar.answer(year))
        assertEquals(17, command.int(1))
        assertEquals(6, command.int(2))
        val calendar = command.message(19)!!.message(7)!!
        return Triple(calendar.int(1), calendar.strings(2), calendar.strings(3))
    }

    @Test
    fun `a year says only where it differs from the plain week`() {
        val year = HolidayYear.of(2026) { it != christmas && (plainWeek(it) || it == saturday) }
        assertEquals(HolidayYear(2026, off = listOf(christmas), worked = listOf(saturday)), year)
        assertEquals(HolidayYear(2026, emptyList(), emptyList()), HolidayYear.of(2026, ::plainWeek))
    }

    @Test
    fun `every date of the year is asked about, and none of another`() {
        val asked = mutableListOf<LocalDate>()
        HolidayYear.of(2028) { asked += it; true }
        assertEquals(366, asked.size)
        assertEquals(d("2028-01-01"), asked.first())
        assertEquals(d("2028-12-31"), asked.last())
    }

    @Test
    fun `the calendar goes out as eight digits a date, in order`() {
        val off = listOf(d("2026-02-16"), d("2026-02-17"), christmas)
        assertEquals(
            Triple(2026, listOf("20260216", "20260217", "20261225"), listOf("20261219")),
            sent(HolidayYear(2026, off, listOf(saturday))),
        )
    }

    @Test
    fun `a list with nothing in it carries one date that changes nothing, because the band refuses it empty`() {
        // 2026 starts on a Thursday: its first day off is a Saturday, and its first working day the 1st.
        assertEquals(Triple(2026, listOf("20260103"), listOf("20260101")), sent(HolidayYear(2026, emptyList(), emptyList())))
        // 2028 starts on a Saturday.
        assertEquals(Triple(2028, listOf("20280101"), listOf("20280103")), sent(HolidayYear(2028, emptyList(), emptyList())))
    }

    @Test
    fun `the date that changes nothing is never one of the other list`() {
        assertEquals(Triple(2026, listOf("20260101"), listOf("20260102")), sent(HolidayYear(2026, listOf(d("2026-01-01")), emptyList())))
        assertEquals(Triple(2026, listOf("20260104"), listOf("20260103")), sent(HolidayYear(2026, emptyList(), listOf(d("2026-01-03")))))
    }

    @Test
    fun `somebody who works every day, or never, still gets both lists`() {
        val (_, off, worked) = sent(HolidayYear.of(2026) { true })
        assertEquals(104, worked.size, "every Saturday and Sunday")
        assertEquals(listOf("20260103"), off, "a weekend among the days off changes nothing: the band only looks for one among the days worked")
        val (_, allOff, none) = sent(HolidayYear.of(2026) { false })
        assertEquals(261, allOff.size, "every Monday to Friday")
        assertEquals(listOf("20260101"), none)
    }

    @Test
    fun `what was sent can be read again, without the dates that change nothing`() {
        val sent = HolidayYear(2026, listOf(d("2026-12-24"), christmas), listOf(saturday))
        assertEquals(sent, HolidayCalendar.read(HolidayCalendar.answer(sent)))
        val plain = HolidayCalendar.read(HolidayCalendar.answer(HolidayYear(2026, emptyList(), emptyList())))!!
        assertEquals(HolidayYear(2026, emptyList(), emptyList()), plain, "only there because the band turns down an empty list")
        assertTrue(HolidayCalendar.isWorkday(d("2026-01-01"), listOf(plain)))
        assertFalse(HolidayCalendar.isWorkday(d("2026-01-03"), listOf(plain)))
        assertNull(HolidayCalendar.read(byteArrayOf(1, 2, 3)), "not a calendar")
        assertNull(HolidayCalendar.read(Alarms.listRequest()))
    }

    @Test
    fun `without a calendar the band counts Monday to Friday`() {
        assertTrue(HolidayCalendar.isWorkday(christmas, emptyList()))
        assertFalse(HolidayCalendar.isWorkday(saturday, emptyList()))
    }

    @Test
    fun `the band looks a date up in the calendar of its own year`() {
        val years = listOf(HolidayYear(2026, listOf(christmas), listOf(saturday)), HolidayYear(2027, listOf(d("2027-01-01")), emptyList()))
        assertFalse(HolidayCalendar.isWorkday(christmas, years))
        assertTrue(HolidayCalendar.isWorkday(saturday, years))
        assertFalse(HolidayCalendar.isWorkday(d("2027-01-01"), years))
        assertTrue(HolidayCalendar.isWorkday(d("2027-01-04"), years))
        assertTrue(HolidayCalendar.isWorkday(d("2028-01-03"), years), "a year it was never told about")
    }

    @Test
    fun `the band asks by year, or by the place of the year when its clock isn't set`() {
        val today = d("2026-12-23")
        assertEquals(2026, HolidayCalendar.yearAsked(2026, today))
        assertEquals(2027, HolidayCalendar.yearAsked(2027, today))
        assertEquals(2026, HolidayCalendar.yearAsked(0, today))
        assertEquals(2026, HolidayCalendar.yearAsked(1970, today))
        assertEquals(2027, HolidayCalendar.yearAsked(1971, today))
    }

    @Test
    fun `the band's answer to a calendar is its status`() {
        fun reply(status: Int?) = ProtoWriter().uint(1, 17).uint(2, 6).apply { if (status != null) uint(100, status) }.toByteArray()
        assertEquals(Incoming.Ack(17, 6, 0), Incoming.parse(17, 6, reply(0)))
        assertEquals(Incoming.Ack(17, 6, 3), Incoming.parse(17, 6, reply(3)))
        assertEquals(Incoming.Ack(17, 6, 0), Incoming.parse(17, 6, reply(null)), "a yes without a number")
    }
}
