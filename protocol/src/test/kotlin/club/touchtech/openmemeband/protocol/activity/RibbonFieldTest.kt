package club.touchtech.openmemeband.protocol.activity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId

class RibbonFieldTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val first = LocalDate.of(2026, 11, 1)

    private fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()

    private fun day(date: LocalDate, hr: (Int) -> Int?) = (0 until 48).map { i ->
        DayRibbon.Reading(start(date) + i * 1800L, hr(i), if (i == 20) 2_400 else 0, null)
    }

    private fun field(days: List<List<DayRibbon.Reading>>, nights: List<DayRibbon.Night> = emptyList()) =
        days.flatten().let { RibbonField.build(first, first.plusDays(days.size - 1L), it, nights, it, nights, emptyList(), zone) }

    @Test
    fun `each day has its half hours and the unusual ones stand out`() {
        val columns = field((0L until 20).map { d -> day(first.plusDays(d)) { i -> 70 + i % 3 + if (d == 10L && i in 30..33) 40 else 0 } })
        assertEquals(20, columns.size)
        assertEquals(first.plusDays(10), columns[10].date)
        assertEquals(24.0, columns[10].hoursRead)
        assertEquals(2.0, columns[10].hoursAbove)
        assertEquals(0.0, columns[9].hoursAbove)
        assertEquals(1.0, columns[9].cells[20]!!.movement)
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
