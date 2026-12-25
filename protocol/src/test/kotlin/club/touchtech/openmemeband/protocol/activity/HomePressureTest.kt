package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.HomePressure.Average
import club.touchtech.openmemeband.protocol.activity.HomePressure.LeftOut
import club.touchtech.openmemeband.protocol.activity.HomePressure.Part
import club.touchtech.openmemeband.protocol.activity.HomePressure.Reading
import club.touchtech.openmemeband.protocol.data.ExternalDays.Point
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomePressureTest {
    private val monday = LocalDate.of(2026, 12, 14)

    /** [day] counts from [monday]. */
    private fun reading(day: Int, hour: Int, systolic: Int, diastolic: Int, minute: Int = 0, pulse: Int? = null, badly: Boolean = false) =
        Reading(monday.plusDays(day.toLong()).atTime(hour, minute), systolic.toDouble(), diastolic.toDouble(), pulse, badly)

    private fun week(vararg readings: Reading) = HomePressure.period(readings.toList(), monday.plusDays(6))

    // ------------------------------------------------------------------ The average

    @Test
    fun `every reading weighs the same, however many its day has`() {
        val week = week(reading(0, 7, 120, 70), reading(0, 7, 120, 70, 2), reading(0, 7, 120, 70, 4), reading(1, 7, 140, 90))
        assertEquals(Average(125, 75, null, 4), week.all, "by day it would be 130/80")
        assertEquals(2, week.days)
    }

    @Test
    fun `half a millimetre goes up, and what is told is what is judged`() {
        val average = HomePressure.average(listOf(reading(0, 7, 129, 71), reading(0, 7, 130, 71)))
        assertEquals(Average(130, 71, null, 2), average)
        assertTrue(average!!.high)
    }

    @Test
    fun `at 130 or at 80 an average is no longer under the limit`() {
        fun high(systolic: Int, diastolic: Int) = HomePressure.average(listOf(reading(0, 7, systolic, diastolic)))!!.high
        assertFalse(high(129, 79))
        assertTrue(high(130, 70))
        assertTrue(high(115, 80))
    }

    @Test
    fun `the pulse is the average of those that tell it`() {
        assertEquals(63, HomePressure.average(listOf(reading(0, 7, 120, 70, pulse = 60), reading(0, 7, 120, 70), reading(0, 7, 120, 70, pulse = 65)))?.pulse)
        assertNull(HomePressure.average(listOf(reading(0, 7, 120, 70)))?.pulse)
    }

    @Test
    fun `without readings there is no average`() {
        assertNull(HomePressure.average(emptyList()))
        val week = week()
        assertNull(week.all)
        assertNull(week.morning)
        assertNull(week.evening)
        assertEquals(0, week.days)
        assertFalse(week.enough)
    }

    // ------------------------------------------------------------------ Mornings, evenings and days

    @Test
    fun `the morning goes to noon, the evening from five until four`() {
        fun part(hour: Int, minute: Int) = HomePressure.part(LocalDateTime.of(2026, 12, 14, hour, minute))
        assertEquals(Part.EVENING, part(3, 59))
        assertEquals(Part.MORNING, part(4, 0))
        assertEquals(Part.MORNING, part(11, 59))
        assertEquals(Part.AFTERNOON, part(12, 0))
        assertEquals(Part.AFTERNOON, part(16, 59))
        assertEquals(Part.EVENING, part(17, 0))
        assertEquals(Part.EVENING, part(0, 0))
    }

    @Test
    fun `morning and evening have an average each, and the afternoon counts in the whole one`() {
        val week = week(reading(0, 7, 130, 80), reading(0, 14, 100, 60), reading(0, 21, 121, 70), reading(1, 7, 134, 84))
        assertEquals(Average(132, 82, null, 2), week.morning)
        assertEquals(Average(121, 70, null, 1), week.evening)
        assertEquals(Average(121, 74, null, 4), week.all, "485 and 294 over 4")
    }

    @Test
    fun `whoever goes to bed after midnight still measured in the evening of that day`() {
        assertEquals(monday, HomePressure.day(monday.plusDays(1).atTime(3, 59)))
        assertEquals(monday.plusDays(1), HomePressure.day(monday.plusDays(1).atTime(4, 0)))
        val week = week(reading(0, 7, 120, 70), reading(1, 0, 120, 70, 36))
        assertEquals(1, week.days)
        assertEquals(1, week.wholeDays)
    }

    @Test
    fun `a week is the seven days up to the given one`() {
        val week = week(reading(-1, 7, 190, 100), reading(0, 7, 120, 70), reading(6, 21, 122, 72), reading(7, 0, 124, 74, 30), reading(7, 7, 190, 100))
        assertEquals(monday, week.from)
        assertEquals(monday.plusDays(6), week.to)
        assertEquals(Average(122, 72, null, 3), week.all)
    }

    // ------------------------------------------------------------------ Enough to go by

    /** Three in the morning and three in the evening, as the guideline asks, on each of the [days]. */
    private fun days(days: IntRange) = days.flatMap { day -> listOf(7, 21).flatMap { hour -> List(3) { reading(day, hour, 124, 76, it * 2) } } }

    @Test
    fun `fourteen readings on four days are enough, fifteen on five and eighteen on six or more`() {
        /** One in the morning and one in the evening of each of these days, and all the others on the first. */
        fun of(readings: Int, days: Int): HomePressure.Period {
            val each = (0 until days).flatMap { listOf(reading(it, 7, 124, 76), reading(it, 21, 124, 76)) }
            return HomePressure.period(each + List(readings - each.size) { reading(0, 8, 124, 76, it) }, monday.plusDays(6)).also { assertEquals(readings, it.all?.readings) }
        }
        for ((days, needed) in listOf(4 to 14, 5 to 15, 6 to 18, 7 to 18)) {
            assertTrue(of(needed, days).enough, "$needed on $days days")
            assertFalse(of(needed - 1, days).enough, "${needed - 1} on $days days")
            assertEquals(needed, of(needed - 1, days).needed, "on $days days")
        }
        assertFalse(of(18, 3).enough, "18 on three days")
        assertEquals(14, of(6, 3).needed)
        assertEquals(14, HomePressure.period(days(0..3) + reading(4, 7, 124, 76), monday.plusDays(6)).needed, "a day without its evening asks for nothing more")
    }

    @Test
    fun `only a day with a morning and an evening makes an average more sure`() {
        fun enough(readings: List<Reading>) = HomePressure.period(readings, monday.plusDays(6)).enough
        assertTrue(enough(days(0..3)))
        assertFalse(enough((0..6).flatMap { day -> List(3) { reading(day, 7, 124, 76, it) } }), "only mornings")
        assertFalse(enough(days(0..2) + reading(3, 7, 124, 76)), "the fourth day has no evening")
        assertFalse(enough(days(0..2) + reading(3, 14, 124, 76) + reading(3, 21, 124, 76)), "an afternoon is no morning")
        assertTrue(enough(days(0..3) + reading(4, 7, 124, 76)), "a morning more takes nothing away")
    }

    @Test
    fun `what stays out doesn't help to make it enough`() {
        val week = HomePressure.period(days(0..2) + reading(3, 7, 124, 76) + reading(3, 21, 124, 76, badly = true) + reading(4, 7, 124, 76, badly = true), monday.plusDays(6))
        assertEquals(3, week.wholeDays)
        assertEquals(4, week.days, "nothing of the fifth counts")
        assertFalse(week.enough)
    }

    // ------------------------------------------------------------------ What stays out

    @Test
    fun `one that the monitor says was badly taken stays out and is counted`() {
        val week = week(reading(0, 7, 120, 70), reading(0, 7, 160, 99, 2, badly = true), reading(0, 7, 200, 99, 4))
        assertEquals(Average(120, 70, null, 1), week.all)
        assertEquals(mapOf(LeftOut.BADLY_TAKEN to 1, LeftOut.UNLIKELY to 1), week.leftOut)
    }

    @Test
    fun `numbers that can hardly be right stay out`() {
        fun out(systolic: Int, diastolic: Int) = HomePressure.leftOut(listOf(reading(0, 7, systolic, diastolic))).single() != null
        assertFalse(out(200, 140))
        assertTrue(out(200, 141), "the lower one over 140")
        assertFalse(out(100, 40))
        assertTrue(out(100, 39), "the lower one under 40")
        assertFalse(out(70, 45))
        assertTrue(out(69, 45), "the upper one under 70")
        assertTrue(out(251, 140), "the upper one over 250")
        assertFalse(out(120, 100))
        assertTrue(out(120, 101), "nearer than 20")
        assertFalse(out(190, 90))
        assertTrue(out(190, 89), "further than 100")
    }

    @Test
    fun `one whose upper number is under the lower number of those beside it stays out`() {
        val good = listOf(reading(0, 7, 125, 80), reading(0, 7, 128, 82, 4))
        val odd = reading(0, 7, 75, 45, 2)
        assertEquals(listOf(null, LeftOut.UNLIKELY, null), HomePressure.leftOut(listOf(good[0], odd, good[1])))
        val first = reading(0, 6, 75, 45)
        assertEquals(listOf(LeftOut.UNLIKELY, null, null), HomePressure.leftOut(listOf(first) + good), "the one beside it goes with the next")
        assertEquals(listOf(LeftOut.UNLIKELY, LeftOut.UNLIKELY), HomePressure.leftOut(listOf(first, good[0])), "nobody can say which of the two is right")
        assertEquals(listOf(null, null), HomePressure.leftOut(listOf(reading(0, 6, 80, 50), good[0])), "80 isn't under 80")
    }

    @Test
    fun `only those of the same day are beside it, and not those that stay out by themselves`() {
        assertEquals(listOf(null, null), HomePressure.leftOut(listOf(reading(0, 21, 125, 80), reading(1, 7, 75, 45))))
        val late = listOf(reading(0, 23, 125, 80, 50), reading(0, 23, 128, 82, 52), reading(1, 0, 75, 45, 30))
        assertEquals(listOf(null, null, LeftOut.UNLIKELY), HomePressure.leftOut(late), "past midnight it is still the same evening")
        assertEquals(listOf(LeftOut.BADLY_TAKEN, null), HomePressure.leftOut(listOf(reading(0, 7, 75, 45, badly = true), reading(0, 7, 125, 80, 2))))
        assertEquals(listOf(LeftOut.UNLIKELY, null), HomePressure.leftOut(listOf(reading(0, 7, 69, 45), reading(0, 7, 125, 80, 2))))
    }

    @Test
    fun `the answers come in the order of the readings, whatever that is`() {
        val newestFirst = listOf(reading(0, 7, 128, 82, 4), reading(0, 7, 75, 45, 2), reading(0, 7, 125, 80))
        assertEquals(listOf(null, LeftOut.UNLIKELY, null), HomePressure.leftOut(newestFirst))
        val mixed = listOf(reading(0, 7, 75, 45), reading(0, 7, 125, 80, 4), reading(0, 7, 76, 46, 2), reading(0, 7, 128, 82, 6))
        assertEquals(List(4) { null }, HomePressure.leftOut(mixed), "by the hour each goes with one beside it")
        assertEquals(emptyList(), HomePressure.leftOut(emptyList()))
    }

    // ------------------------------------------------------------------ The chart

    @Test
    fun `a point is the average of all the readings of its days`() {
        val readings = listOf(reading(0, 7, 120, 70), reading(0, 21, 121, 70), reading(2, 7, 140, 90), reading(3, 1, 130, 80))
        val first = monday.toEpochDay()
        assertEquals(
            listOf(Point(first, first, 121.0, 70.0), null, Point(first + 2, first + 2, 135.0, 85.0), null),
            HomePressure.points(readings, monday.plusDays(3), 4, 1),
        )
        assertEquals(listOf(null, Point(first - 3, first + 3, 128.0, 78.0)), HomePressure.points(readings, monday.plusDays(3), 2, 7), "511 and 310 over 4, not by day")
    }

    // ------------------------------------------------------------------ One that can't wait

    @Test
    fun `from 180 or 110 on a single reading is worth a word`() {
        assertFalse(HomePressure.alarming(179.0, 109.0))
        assertTrue(HomePressure.alarming(180.0, 90.0))
        assertTrue(HomePressure.alarming(150.0, 110.0))
    }
}
