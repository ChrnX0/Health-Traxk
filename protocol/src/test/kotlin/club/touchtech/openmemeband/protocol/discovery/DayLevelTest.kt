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
    fun `the hours read on too few other days are left out of both`() {
        // Up until four on a day before which nothing was read in the small hours, or only on six days.
        val late = hours(day, read = (0..3) + (10..14))
        val common = hours(day, read = 10..14)
        val alone = told(sixWeeks { 7..23 } + (day to common))
        for (nights in listOf(0, 6)) {
            val level = told(sixWeeks { back -> if (back <= nights) 0..23 else 7..23 } + (day to late))
            assertEquals(alone.value, level.value, "$nights nights read")
            assertEquals(alone.range, level.range, "$nights nights read")
            assertEquals(42, level.days)
        }
        val seven = told(sixWeeks { back -> if (back <= 7) 0..23 else 7..23 } + (day to late))
        assertEquals(late.values.flatten().average(), seven.value, "from seven days on an hour counts")
        assertEquals(7, seven.days)
        val ill = setOf(day.minusDays(4).toEpochDay())
        assertEquals(alone.value, told(sixWeeks { back -> if (back <= 7) 0..23 else 7..23 } + (day to late), unusual = ill).value, "one of the seven was marked")
        // Of the days off only two were read at night: those at work say nothing of the small hours of this one.
        val saturday = day.plusDays(3)
        val off = told(sixWeeks(until = saturday) { back -> if (back !in listOf(7L, 14L) && !week.works(saturday.minusDays(back))) 7..23 else 0..23 } +
            (saturday to hours(saturday, read = (0..3) + (10..14))), saturday, calendar = week)
        assertEquals(hours(saturday, read = 10..14).values.flatten().average(), off.value)
        assertEquals(DayKind.OFF to 12, off.of to off.days)
    }

    @Test
    fun `with fewer than three hours that other days have too, it is told for all of them, and held against none`() {
        val late = hours(day, read = (0..3) + (10..11))
        val level = told(sixWeeks { 7..23 } + (day to late))
        assertEquals(late.values.flatten().average(), level.value)
        assertNull(level.range)
        assertEquals(0, level.days)
        val three = told(sixWeeks { 7..23 } + (day to hours(day, read = (0..3) + (10..12))))
        assertEquals(hours(day, read = 10..12).values.flatten().average(), three.value)
        assertEquals(42, three.days)
    }

    @Test
    fun `it is compared as it is printed, with the whole numbers of its range`() {
        fun at(value: Double, from: Double = 64.2, to: Double = 73.6) = DayLevel(value, from..to, 42, null, emptyMap())
        assertEquals(65..73, at(70.0).whole)
        assertEquals(64..74, at(70.0, 64.0, 74.0).whole)
        // "74" is never told to be within "65 to 73", nor "65" below it.
        val places = listOf(64.4, 64.5, 73.4, 73.5, 73.7).map { at(it).position }
        val (below, within, above) = PersonalRange.Position.entries
        assertEquals(listOf(below, within, within, above, above), places)
        assertNull(DayLevel(70.0, null, 3, null, emptyMap()).whole)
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
        fun afternoons(days: Int) = told(sixWeeks { back -> if (back > days) 0..11 else 0..23 } + (day to hours(day, read = 0..11))).hours.keys
        assertEquals((0..11).toSet(), afternoons(6), "the afternoon was only read on six days")
        assertEquals((0..23).toSet(), afternoons(7))
        val turns = told(sixWeeks { back -> if (back % 2 == 0L) 0..11 else 12..23 } + (day to hours(day, read = 0..11)))
        assertEquals((0..23).toSet() to 21, turns.hours.keys to turns.days, "the days that have none of the hours read say what is usual in the others")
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

    /** Asleep at 50 on some days and up at 80 on the others, an hour has a middle that no day has, and nine in ten around it would go far beyond both. */
    @Test
    fun `an hour slept on some days only is never usual beyond what was read in it`() {
        val days = (1L..42).associate { back -> day.minusDays(back) to (0..23).associateWith { h -> List(4) { if (h < 7 || (h == 7 && back % 2 == 0L)) 50.0 else 80.0 } } }
        val usual = assertNotNull(DayLevel.of(days + (day to days.getValue(day.minusDays(1))), day, emptySet(), always, 30.0..220.0)).hours
        assertEquals(49.0..81.0, usual.getValue(7), "less than one point between two days says nothing")
        assertTrue(50.0 in usual.getValue(6) && 80.0 in usual.getValue(8))
        assertTrue(usual.getValue(6).start >= 49 && usual.getValue(8).endInclusive <= 81, "$usual")
    }

    @Test
    fun `two odd days of six weeks don't stretch an hour to all that was read in it`() {
        val odd = mapOf(3L to 40, 4L to -14).entries.associate { (back, more) -> day.minusDays(back).let { it to hours(it, more = more) } }
        val usual = told(sixWeeks() + odd + (day to hours(day))).hours.getValue(12)
        assertTrue(usual.start > 28 && usual.endInclusive < 40, "$usual, where all the others were read from 32 to 36")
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
