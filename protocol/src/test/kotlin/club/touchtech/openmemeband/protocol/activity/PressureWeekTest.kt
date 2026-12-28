package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.HomePressure.Part
import club.touchtech.openmemeband.protocol.activity.HomePressure.Reading
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Day
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Due
import club.touchtech.openmemeband.protocol.activity.PressureWeek.More
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Turn
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PressureWeekTest {
    private val monday = LocalDate.of(2026, 12, 14)
    private val friday = monday.plusDays(4)

    /** Five days from [monday] on, at seven and at eight in the evening. */
    private val plan = Plan(monday, 5, LocalTime.of(7, 0), LocalTime.of(20, 0))

    /** [day] counts from [monday]. */
    private fun at(day: Int, hour: Int, minute: Int = 0): LocalDateTime = monday.plusDays(day.toLong()).atTime(hour, minute)

    /** [count] readings that go together, two minutes apart. */
    private fun readings(day: Int, hour: Int, count: Int = 3, badly: Boolean = false) = List(count) { Reading(at(day, hour, it * 2), 120.0, 70.0, 60, badly) }

    /** The three of each morning and each evening of [days]. */
    private fun whole(vararg days: Int) = days.flatMap { readings(it, 7) + readings(it, 20) }

    private fun progress(now: LocalDateTime, vararg readings: List<Reading>, plan: Plan = this.plan) = PressureWeek.progress(plan, readings.toList().flatten(), now)

    // ------------------------------------------------------------------ The plan

    @Test
    fun `a plan goes from its first day to its last`() {
        assertEquals(friday, plan.to)
        assertEquals(monday.plusDays(3), plan.copy(days = 4).to)
    }

    @Test
    fun `it can be as long as the guideline says, and no shorter than an average takes`() {
        assertEquals(listOf(4, 5, 6), PressureWeek.LENGTHS.toList())
        assertEquals(HomePressure.DAYS, PressureWeek.LENGTHS.first)
    }

    @Test
    fun `it begins this morning, or the next one once the morning is over`() {
        assertEquals(monday, PressureWeek.firstDay(at(0, 4)))
        assertEquals(monday, PressureWeek.firstDay(at(0, 11, 59)))
        assertEquals(monday.plusDays(1), PressureWeek.firstDay(at(0, 12)))
        assertEquals(monday.plusDays(1), PressureWeek.firstDay(at(0, 23, 59)))
        assertEquals(monday, PressureWeek.firstDay(at(0, 0, 30)), "the evening before still goes on, and the morning that comes is of this date")
    }

    @Test
    fun `an hour is of the morning, or of the evening until four`() {
        fun fits(part: Part, hour: Int, minute: Int = 0) = PressureWeek.fits(part, LocalTime.of(hour, minute))
        assertTrue(fits(Part.MORNING, 4))
        assertTrue(fits(Part.MORNING, 11, 59))
        assertFalse(fits(Part.MORNING, 3, 59))
        assertFalse(fits(Part.MORNING, 12))
        assertTrue(fits(Part.EVENING, 17))
        assertTrue(fits(Part.EVENING, 0))
        assertTrue(fits(Part.EVENING, 3, 59))
        assertFalse(fits(Part.EVENING, 16, 59))
        assertFalse(fits(Part.EVENING, 4))
    }

    // ------------------------------------------------------------------ What was measured

    @Test
    fun `each day tells how many were measured in its morning and in its evening`() {
        val days = progress(at(1, 21), readings(0, 7), readings(0, 20, 2), readings(1, 8, 1)).days
        assertEquals(
            listOf(Day(monday, 3, 2), Day(monday.plusDays(1), 1, 0), Day(monday.plusDays(2), 0, 0), Day(monday.plusDays(3), 0, 0), Day(friday, 0, 0)), days,
        )
    }

    @Test
    fun `what the average goes without isn't measured yet`() {
        val unlikely = listOf(Reading(at(0, 7, 30), 120.0, 118.0))
        assertEquals(1, progress(at(0, 8), readings(0, 7, 1), readings(0, 8, 2, badly = true), unlikely).days.first().morning)
    }

    @Test
    fun `more than three are all told`() {
        val now = progress(at(0, 8), readings(0, 7, 5))
        assertEquals(5, now.days.first().morning)
        assertNull(now.due)
    }

    @Test
    fun `the afternoon is of neither, and after midnight it is still the evening before`() {
        val days = progress(at(1, 5), readings(0, 14), readings(1, 1)).days
        assertEquals(Day(monday, 0, 3), days[0])
        assertEquals(Day(monday.plusDays(1), 0, 0), days[1])
    }

    // ------------------------------------------------------------------ What comes now

    @Test
    fun `before its first day nothing is due`() {
        val now = progress(at(-1, 21), readings(-1, 20))
        assertNull(now.number)
        assertNull(now.due)
        assertEquals(Turn(monday, Part.MORNING, at(0, 7)), now.next)
        assertFalse(now.over)
    }

    @Test
    fun `a morning is due from four on until its three are there`() {
        val morning = Turn(monday, Part.MORNING, at(0, 7))
        assertNull(progress(at(0, 3, 59)).due)
        assertEquals(Due(morning, 3), progress(at(0, 4)).due)
        assertEquals(Due(morning, 1), progress(at(0, 7, 5), readings(0, 7, 2)).due)
        assertNull(progress(at(0, 7, 5), readings(0, 7)).due)
        assertEquals(Due(morning, 3), progress(at(0, 11, 59)).due)
        assertNull(progress(at(0, 12)).due)
    }

    @Test
    fun `an evening is due from five in the afternoon until four`() {
        val evening = Turn(monday, Part.EVENING, at(0, 20))
        assertNull(progress(at(0, 16, 59)).due)
        assertEquals(Due(evening, 3), progress(at(0, 17)).due)
        assertEquals(Due(evening, 2), progress(at(1, 3, 59), readings(0, 20, 1)).due)
        assertEquals(Part.MORNING, progress(at(1, 4)).due?.turn?.part)
    }

    @Test
    fun `the next one is the first that hasn't begun`() {
        val evening = Turn(monday, Part.EVENING, at(0, 20))
        val morning = Turn(monday.plusDays(1), Part.MORNING, at(1, 7))
        assertEquals(evening, progress(at(0, 4, 30), readings(0, 4)).next, "measured before the chosen hour")
        assertEquals(evening, progress(at(0, 14)).next)
        assertEquals(morning, progress(at(0, 17)).next)
        assertEquals(morning, progress(at(1, 2), readings(0, 20)).next)
        assertNull(progress(at(4, 17)).next, "nothing comes after the last evening")
    }

    @Test
    fun `the days are numbered, and one lasts until four`() {
        assertEquals(1, progress(at(0, 4)).number)
        assertEquals(1, progress(at(1, 3, 59)).number)
        assertEquals(2, progress(at(1, 4)).number)
        assertEquals(5, progress(at(4, 22)).number)
    }

    @Test
    fun `an hour after midnight is of the next date, and four is where the morning begins`() {
        val late = plan.copy(evening = LocalTime.of(0, 30))
        assertEquals(Turn(monday, Part.EVENING, at(1, 0, 30)), progress(at(0, 14), plan = late).next)
        assertEquals(Turn(monday, Part.MORNING, at(0, 4)), progress(at(-1, 14), plan = plan.copy(morning = LocalTime.of(4, 0))).next)
    }

    // ------------------------------------------------------------------ The end

    @Test
    fun `it is over once the last evening is measured`() {
        val almost = progress(at(4, 20, 5), whole(0, 1, 2, 3), readings(4, 7), readings(4, 20, 2))
        assertFalse(almost.over)
        assertEquals(1, almost.due?.left)
        val now = progress(at(4, 20, 10), whole(0, 1, 2, 3, 4))
        assertTrue(now.over)
        assertNull(now.due)
        assertNull(now.next)
        assertNull(now.number)
        assertTrue(now.enough)
    }

    @Test
    fun `or once the last evening is gone`() {
        assertFalse(progress(at(5, 3, 59), whole(0, 1, 2, 3)).over)
        val now = progress(at(5, 4), whole(0, 1, 2, 3))
        assertTrue(now.over)
        assertTrue(now.enough, "four whole days are what an average takes")
    }

    @Test
    fun `the last evening may end after midnight, and is still of its day`() {
        val now = progress(at(5, 1, 10), whole(1, 2, 3), readings(4, 7), readings(5, 1))
        assertTrue(now.over)
        assertTrue(now.enough, "the last day counts as the others do")
        assertFalse(now.gone)
    }

    @Test
    fun `a monitor whose clock is a day ahead doesn't leave it half over`() {
        val measured = progress(at(3, 21), whole(0, 1, 2), readings(3, 7), readings(4, 20))
        assertTrue(measured.over)
        assertNull(measured.due)
        assertNull(measured.next)
        assertFalse(progress(at(4, 19), whole(0, 1, 2, 3), readings(5, 7, 1)).gone, "its last evening goes on")
    }

    @Test
    fun `with too few it is over without being enough`() {
        val now = progress(at(5, 4), whole(0, 1, 2), readings(3, 7), readings(4, 20))
        assertTrue(now.over)
        assertFalse(now.enough)
    }

    @Test
    fun `what was measured just before counts, as it does in the average of the page`() {
        assertTrue(progress(at(5, 4), whole(-1), whole(0, 1, 2)).enough, "the seven days up to the last reading have four whole ones")
        assertFalse(progress(at(5, 4), whole(-5), whole(0, 1, 2)).enough, "too long ago")
        assertTrue(progress(at(5, 4), whole(-4), whole(0, 1, 2)).enough, "the last reading is of the third day, and the week ends there")
        assertFalse(progress(at(5, 4), whole(-4), whole(0, 1, 2), readings(4, 20, 1, badly = true)).enough, "it ends with the last one also where that doesn't count")
    }

    /** There may be an average of the days before it, and that one says nothing of the week. */
    @Test
    fun `a week in which nothing was measured hasn't enough, whatever there was before`() {
        val before = whole(-4, -3, -2, -1)
        assertFalse(progress(at(5, 4), before).enough)
        assertTrue(progress(at(5, 4), before, readings(0, 7, 1)).enough, "a single one is of the week, and the seven days up to it have what it takes")
    }

    @Test
    fun `what comes after it doesn't make it enough`() {
        assertFalse(progress(at(5, 22), whole(0, 1, 2), whole(5)).enough)
    }

    @Test
    fun `its end is told for a week, or until later readings make an average of other days`() {
        val measured = whole(0, 1, 2, 3, 4)
        assertFalse(progress(at(4, 22), measured).gone)
        assertFalse(progress(at(12, 3), measured).gone)
        assertTrue(progress(at(12, 4), measured).gone)
        assertTrue(progress(at(6, 8), measured, readings(6, 7, 1)).gone, "the average on the page is no longer the one of these days")
        assertTrue(progress(at(11, 8), measured, readings(11, 7, 1)).gone, "and a single one may leave it with too few")
        assertFalse(progress(at(2, 8), whole(0, 1), readings(2, 7)).gone, "it still goes on")
    }

    @Test
    fun `without enough it stays until there is`() {
        assertFalse(progress(at(6, 8), whole(0, 1), whole(5)).gone, "three whole days are too few")
        assertTrue(progress(at(6, 8), whole(0, 1, 2), whole(5)).gone, "four")
    }

    // ------------------------------------------------------------------ More days

    @Test
    fun `over without enough it says how many more days would do`() {
        assertEquals(More(plan.copy(days = 6), 1), progress(at(5, 4), whole(0, 1, 2), readings(3, 7), readings(4, 20)).more)
        assertEquals(More(plan.copy(days = 7), 2), progress(at(5, 4), whole(0, 1)).more)
        val fewEach = (0..4).flatMap { readings(it, 7, 1) + readings(it, 20, 1) }
        assertEquals(More(plan.copy(days = 7), 2), progress(at(5, 4), fewEach).more, "the days are enough and the readings aren't: one more day has 16 of 18")
        assertEquals(More(plan.copy(days = 6), 1), progress(at(5, 4), fewEach, readings(0, 8, 1), readings(1, 8, 1)).more, "with two more it has them")
    }

    @Test
    fun `the first of them is this one while its morning lasts, and else the next`() {
        val measured = whole(0, 1, 2)
        assertEquals(6, progress(at(4, 22), measured, readings(4, 20)).more?.plan?.days, "over since its last evening was measured")
        assertEquals(More(plan.copy(days = 6), 1), progress(at(5, 11, 59), measured).more)
        assertEquals(More(plan.copy(days = 7), 1), progress(at(5, 12), measured).more, "the day between them is lost")
        assertEquals(More(plan.copy(days = 7), 1), progress(at(6, 9), measured).more)
    }

    @Test
    fun `there are none where more than seven days would have to hold them`() {
        assertNull(progress(at(5, 4), whole(0)).more, "three")
        assertNull(progress(at(6, 13), whole(0, 1, 2)).more, "the next is the eighth")
        assertNull(progress(at(6, 13), whole(1, 2, 3)).more, "also where the eighth would do")
        assertNull(progress(at(7, 21), whole(0, 1, 2), plan = plan.copy(days = 7)).more)
    }

    @Test
    fun `what was measured just before a short plan counts for them as well`() {
        assertEquals(More(plan.copy(days = 5), 1), progress(at(4, 4), whole(-1), whole(0, 1), plan = plan.copy(days = 4)).more)
        assertEquals(More(plan.copy(days = 6), 2), progress(at(4, 4), whole(-3), whole(0, 1), plan = plan.copy(days = 4)).more, "the week would leave it behind")
    }

    @Test
    fun `there are none while it goes on, or with enough`() {
        assertNull(progress(at(2, 21), whole(0, 1)).more)
        assertNull(progress(at(5, 4), whole(0, 1, 2, 3)).more)
    }

    // ------------------------------------------------------------------ Being reminded

    @Test
    fun `who is reminded is told from the chosen hour on, until its part is over`() {
        val morning = Turn(monday, Part.MORNING, at(0, 7))
        val evening = Turn(monday, Part.EVENING, at(0, 20))
        assertNull(PressureWeek.called(plan, at(0, 6, 59)))
        assertEquals(morning, PressureWeek.called(plan, at(0, 7)))
        assertEquals(morning, PressureWeek.called(plan, at(0, 11, 59)))
        assertNull(PressureWeek.called(plan, at(0, 12)))
        assertNull(PressureWeek.called(plan, at(0, 19, 59)))
        assertEquals(evening, PressureWeek.called(plan, at(1, 3, 59)))
        assertNull(PressureWeek.called(plan, at(-1, 7)))
        assertNull(PressureWeek.called(plan, at(5, 7)))
    }

    @Test
    fun `a part is over at noon, and at four in the morning`() {
        assertEquals(at(0, 12), Turn(monday, Part.MORNING, at(0, 7)).ends)
        assertEquals(at(1, 4), Turn(monday, Part.EVENING, at(0, 20)).ends)
        assertEquals(at(1, 4), Turn(monday, Part.EVENING, at(1, 0, 30)).ends)
    }

    @Test
    fun `the next call is at the next chosen hour`() {
        assertEquals(at(0, 7), PressureWeek.next(plan, at(-3, 15))?.at)
        assertEquals(at(0, 7), PressureWeek.next(plan, at(0, 6, 59))?.at)
        assertEquals(at(0, 20), PressureWeek.next(plan, at(0, 7))?.at, "the one of now has been called")
        assertEquals(at(1, 7), PressureWeek.next(plan, at(0, 20))?.at)
        assertNull(PressureWeek.next(plan, at(4, 20)))
        assertEquals(at(1, 0, 30), PressureWeek.next(plan.copy(evening = LocalTime.of(0, 30)), at(0, 23))?.at)
    }
}
