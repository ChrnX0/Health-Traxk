package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

class RibbonFieldTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val first = LocalDate.of(2026, 11, 1)

    private fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()

    private fun day(date: LocalDate, hr: (Int) -> Int?) = (0 until 48).map { i ->
        DayRibbon.Reading(start(date) + i * 1800L, hr(i), if (i == 20) 2_400 else 0, null)
    }

    private fun field(days: List<List<DayRibbon.Reading>>, nights: List<DayRibbon.Night> = emptyList(), marked: List<Int> = emptyList()) =
        RibbonField.build(first, first.plusDays(days.size - 1L), days.flatten(), nights, emptyList(), zone, marked.map { first.plusDays(it.toLong()).toEpochDay() }.toSet())

    /** [count] days, none like the other: each half hour a few beats off the usual 70, and each whole day a little too. [more] is on top of that. */
    private fun life(count: Int, seed: Int, more: (day: Int, halfHour: Int) -> Int? = { _, _ -> 0 }): List<List<DayRibbon.Reading>> {
        val chance = java.util.Random(seed.toLong())
        return List(count) { d ->
            val whole = 2.5 * chance.nextGaussian()
            day(first.plusDays(d.toLong())) { i -> (70 + whole + 7 * chance.nextGaussian()).let { hr -> more(d, i)?.let { (hr + it).roundToInt() } } }
        }
    }

    @Test
    fun `each day has its half hours and the unusual ones stand out`() {
        val columns = field((0L until 20).map { d -> day(first.plusDays(d)) { i -> 70 + i % 3 + if (d == 10L && i in 30..33) 40 else 0 } })
        assertEquals(20, columns.size)
        assertEquals(first.plusDays(10), columns[10].date)
        assertEquals(24.0, columns[10].hoursRead)
        assertEquals(2.0, columns[10].apart)
        assertEquals(0.0, columns[9].apart)
        assertEquals(1.0, columns[9].cells[20]!!.movement)
    }

    @Test
    fun `after a fever the ordinary days aren't drawn as low ones`() {
        val days = (0L until 20).map { d -> day(first.plusDays(d)) { 70 + if (d in 4..15) 20 else 0 } }
        assertEquals(-24.0, field(days).last().apart)
        assertEquals(0.0, field(days, marked = (4..15).toList()).last().apart)
    }

    @Test
    fun `most ordinary days have nothing to tell`() {
        val told = (0 until 20).flatMap { seed -> field(life(60, seed)).drop(PersonalRange.MIN_NIGHTS).map { it.apart!! != 0.0 } }
        assertTrue(told.count { it } in 1..told.size / 5, "${told.count { it }} of ${told.size}, when one in ten is out of the range and a few have an hour far out by chance")
    }

    @Test
    fun `a day that is high as a whole tells all its high hours, and a low one its low hours`() {
        for ((shift, sign) in listOf(12 to 1, -12 to -1)) {
            val apart = field(life(40, 1) { d, _ -> if (d == 39) shift else 0 }).last().apart!! * sign
            assertTrue(apart in 12.0..24.0, "$apart h")
        }
    }

    @Test
    fun `an hour far above is told on any day, and half an hour isn't`() {
        fun apart(ran: IntRange) = field((0L until 40).map { d -> day(first.plusDays(d)) { i -> 70 + i % 3 + if (d == 39L && i in ran) 60 else 0 } }).last().apart
        assertEquals(1.0, apart(36..37))
        assertEquals(0.0, apart(36..36))
        assertEquals(0.0, apart(IntRange.EMPTY))
    }

    @Test
    fun `the days of an illness don't hide the next one`() {
        val days = life(40, 3) { d, _ -> if (d in 10..24 || d == 39) 12 else 0 }
        assertTrue(field(days).last().apart!! < 12.0, "half of the days were like it")
        assertTrue(field(days, marked = (10..24).toList()).last().apart!! >= 12.0)
    }

    @Test
    fun `few hours aren't held against whole days, nor any without days before`() {
        // Until then the band was only on at night.
        val nights = life(40, 4) { d, i -> if (d == 39 || i < 16) 0 else null }
        assertEquals(0.0, field(nights).last().apart)
        assertNull(field(life(4, 5)).last().apart, "nothing is usual yet")
        assertNull(field(life(40, 6) { d, _ -> if (d == 39) null else 0 }).last().apart, "nothing but steps was read")
    }

    @Test
    fun `a day still going is held against the same hours of the others`() {
        // High until noon and low after it, and the other way round the next day: as a whole they are all alike.
        val turning = life(41, 7) { d, i -> (if ((i < 24) == (d % 2 == 0)) 10 else -10).takeIf { d < 40 || i < 24 } }
        assertEquals(0.0, field(turning).last().apart, "half of the mornings are like this one")
        val fever = field(life(40, 8) { d, i -> if (d < 39) 0 else 12.takeIf { i < 24 } }).last().apart!!
        assertTrue(fever in 6.0..12.0, "$fever h")
    }

    @Test
    fun `what was not read stays empty`() {
        val columns = field((0L until 8).map { d -> day(first.plusDays(d)) { i -> if (d == 3L || i > 40) null else 70 } })
        assertNull(columns[2].cells[45])
        assertEquals(0.5, columns[3].hoursRead, "only the half hour with steps")
    }

    @Test
    fun `sleep is told apart and keeps no movement`() {
        val nights = (0L until 8).map { d -> DayRibbon.Night(start(first.plusDays(d)), start(first.plusDays(d)) + 6 * 3600, false, emptyList()) }
        val cells = field((0L until 8).map { d -> day(first.plusDays(d)) { i -> if (i < 12) 50 else 75 } }, nights)[5].cells
        assertTrue(cells[11]!!.asleep)
        assertTrue(!cells[12]!!.asleep)
        assertEquals(0.0, cells[3]!!.pulse!!, 0.01)
    }
}
