package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UsualTest {
    @Test
    fun `the usual is the middle one of a week of days or more`() {
        assertNull(usualOf(List(6) { 9 }))
        assertEquals(9, usualOf(listOf(4, 9, 9, 10, 12, 8, 14)))
        assertEquals(10, usualOf(listOf(4, 9, 9, 10, 12, 10, 14, 13)))
    }

    @Test
    fun `one odd day does not move the usual`() {
        assertEquals(9, usualOf(listOf(4, 9, 9, 10, 12, 8, 180)))
    }

    @Test
    fun `what is usual on a day off comes from the others, once there is a week of them`() {
        val calendar = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
        /** Of so many [days] from a Monday on, with twelve on those of work and eight on those off. */
        fun usual(days: Int, kind: DayKind) = usualOf(List(days) { LocalDate.of(2026, 11, 2).plusDays(it.toLong()) }.associateWith { if (calendar.works(it)) 12 else 8 }, kind, calendar)
        assertEquals(listOf<Usual?>(Usual(12, DayKind.WORK), Usual(8, DayKind.OFF)), DayKind.entries.map { usual(27, it) })
        assertEquals(Usual(12, of = null), usual(26, DayKind.OFF), "six days off are too few")
        assertEquals(Usual(12, of = null), usual(7, DayKind.WORK), "five of work too")
        assertNull(usual(6, DayKind.WORK))
    }
}
