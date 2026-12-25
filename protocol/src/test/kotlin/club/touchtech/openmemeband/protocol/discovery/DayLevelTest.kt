package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A made-up stress: low asleep, higher in the hours of work, and each day one to two points above or below the one before. */
class DayLevelTest {
    /** A Wednesday. */
    private val day = LocalDate.of(2026, 9, 16)
    private val week = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
    private val always = WorkCalendar(emptySet())

    /** The four quarters of each hour of [date], [more] than usual in each, and with [work] points more from 8 to 18 on a day of it. */
    private fun hours(date: LocalDate, work: Int = 0, more: Int = 0, read: Iterable<Int> = 0..23): Map<Int, List<Double>> = read.associateWith { h ->
        val usual = if (h < 7) 16 else 34
        List(4) { (usual + (if (h in 8..17 && week.works(date)) work else 0) + (date.toEpochDay() % 5 - 2) + more).toDouble() }
    }

    private fun sixWeeks(until: LocalDate = day, work: Int = 0, read: (Long) -> Iterable<Int> = { 0..23 }): Map<LocalDate, Map<Int, List<Double>>> =
        (1L..42).associate { until.minusDays(it).let { d -> d to hours(d, work, read = read(it)) } }

    private fun known(days: Map<LocalDate, Map<Int, List<Double>>>, date: LocalDate = day, unusual: Set<Long> = emptySet(), calendar: WorkCalendar = always) =
        DayLevel.of(days, date, unusual, calendar, scale = 1.0..100.0)

    private fun told(days: Map<LocalDate, Map<Int, List<Double>>>, date: LocalDate = day, unusual: Set<Long> = emptySet(), calendar: WorkCalendar = always) =
        assertNotNull(known(days, date, unusual, calendar))

    private fun DayLevel.inside() = position == PersonalRange.Position.WITHIN

    @Test
    fun `a morning is held against the mornings before it, not against whole days`() {
        val morning = hours(day, read = 0..11)
        val level = told(sixWeeks() + (day to morning))
        assertEquals(morning.values.flatten().average(), level.value)
        assertTrue(level.inside(), "$level")
        // The whole day is higher, for it has the afternoon in it too.
        val whole = assertNotNull(told(sixWeeks() + (day to hours(day))).range)
        assertTrue(level.value < whole.start, "$level against $whole")
        assertEquals(PersonalRange.Position.ABOVE, told(sixWeeks() + (day to hours(day, more = 9, read = 0..11))).position, "nine points more all morning")
        assertEquals(PersonalRange.Position.BELOW, told(sixWeeks() + (day to hours(day, more = -9, read = 0..11))).position, "nine points less")
    }

    @Test
    fun `the hours without the band move neither a day nor what is usual`() {
        // One day in three was only read at night, when the stress is lowest.
        val days = sixWeeks { back -> if (back % 3 == 0L) 0..6 else 0..23 }
        val level = told(days + (day to hours(day)))
        assertEquals(told(days.filterValues { it.size == 24 } + (day to hours(day))).range, level.range)
        assertEquals(28, level.days)
        // With a few of the hours missing it still counts, by the ones it has.
        assertEquals(42, told(sixWeeks { back -> if (back % 3 == 0L) 4..23 else 0..23 } + (day to hours(day))).days)
        val evening = told(sixWeeks() + (day to hours(day, read = 18..23)))
        assertTrue(evening.inside(), "read only in the evening: $evening")
    }

    @Test
    fun `a day off is held against the other days off`() {
        val saturday = day.plusDays(3)
        val days = sixWeeks(until = saturday, work = 20)
        val off = told(days + (saturday to hours(saturday)), saturday, calendar = week)
        assertTrue(off.inside(), "$off")
        assertEquals(DayKind.OFF to 12, off.of to off.days)
        assertEquals(PersonalRange.Position.ABOVE, told(days + (saturday to hours(saturday, more = 8)), saturday, calendar = week).position)
        val friday = saturday.minusDays(1)
        assertEquals(DayKind.WORK, told(sixWeeks(until = friday, work = 20) + (friday to hours(friday, 20)), friday, calendar = week).of)
        assertNull(told(days + (saturday to hours(saturday)), saturday).of, "someone who never has a day off")
    }

    @Test
    fun `the marked days don't say what is usual`() {
        val fever = (3L..9).map { day.minusDays(it) }
        val days = sixWeeks() + fever.associateWith { hours(it, more = 30) }
        val without = told(sixWeeks().filterKeys { it !in fever } + (day to hours(day)))
        assertEquals(without.range, told(days + (day to hours(day)), unusual = fever.map { it.toEpochDay() }.toSet()).range)
    }

    @Test
    fun `it takes a week of days to say what is usual, and three hours to say anything of a day`() {
        val few = sixWeeks().filterKeys { it >= day.minusDays(6) }
        val level = told(few + (day to hours(day)))
        assertNull(level.range)
        assertNull(level.position)
        assertEquals(6, level.days)
        assertNotNull(told(sixWeeks().filterKeys { it >= day.minusDays(7) } + (day to hours(day))).range)
        assertNull(known(sixWeeks() + (day to hours(day, read = 0..1))))
        assertNull(known(sixWeeks()), "a day without the band")
        assertNull(told(sixWeeks(until = day.minusDays(43)) + (day to hours(day))).range, "days of long ago")
    }

    @Test
    fun `each hour has a range of its own, also those still to come`() {
        val level = told(sixWeeks(work = 20) + (day to hours(day, 20, read = 0..11)), calendar = week)
        assertEquals((0..23).toSet(), level.hours.keys)
        for ((hour, usual) in level.hours) assertTrue(hours(day, 20).getValue(hour).all { it in usual }, "$hour h: $usual")
        assertTrue(level.hours.getValue(12).start > level.hours.getValue(20).endInclusive, "higher at work than in the evening")
        val some = told(sixWeeks { back -> if (back > 5) 0..11 else 0..23 } + (day to hours(day, read = 0..11)))
        assertEquals((0..11).toSet(), some.hours.keys, "the afternoon was only read on five days")
    }

    @Test
    fun `an hour counts as much as any other in a day, however much of it was read`() {
        val uneven = mapOf(0 to listOf(10.0), 1 to List(4) { 40.0 }, 2 to List(4) { 70.0 })
        assertEquals(40.0, told(sixWeeks() + (day to uneven)).value)
    }

    /** The line of a day is drawn by the quarter of an hour, and those go up and down more than the averages of whole hours. */
    @Test
    fun `about nine in ten quarters of common days fall in the ranges of their hours`() {
        val chance = java.util.Random(4)
        val days = (0L..60).associate { back ->
            day.minusDays(back).let { d -> d to hours(d).mapValues { (_, read) -> read.map { (it + 8 * chance.nextGaussian()).coerceIn(1.0, 100.0) } } }
        }
        val fell = (0L..18).map { day.minusDays(it) }.flatMap { date ->
            val usual = told(days, date).hours
            days.getValue(date).flatMap { (hour, read) -> read.map { it in usual.getValue(hour) } }
        }
        val share = fell.count { it } / fell.size.toDouble()
        assertTrue(share in 0.87..0.94, "$share of ${fell.size}")
    }

    @Test
    fun `the range of an hour stays within what the number can be`() {
        val chance = java.util.Random(4)
        // Most close to one end of the scale, and a few far from it: in the morning to the lowest, in the afternoon to the highest.
        val days = (0L..42).associate { back ->
            day.minusDays(back) to (0..23).associateWith { h -> List(4) { (30 * chance.nextDouble().pow(3)).let { if (h < 12) 1 + it else 100 - it } } }
        }
        val usual = told(days).hours
        assertEquals(List(12) { 1.0 }, (0..11).map { usual.getValue(it).start })
        assertEquals(List(12) { 100.0 }, (12..23).map { usual.getValue(it).endInclusive })
    }
}
