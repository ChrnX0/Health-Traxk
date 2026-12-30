package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DayLineTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 12, 24)

    private fun at(day: LocalDate, minute: Int) = LocalDayWindow.bounds(day, zone).first + minute * 60L

    private fun rates(vararg rows: Pair<Long, Int>) = HeartRates(rows.map { it.first }.toLongArray(), rows.map { it.second }.toIntArray())

    @Test
    fun `five minutes are their mean and the rest is a gap`() {
        val line = DayLine.of(today, zone, rates(at(today, 0) to 60, at(today, 4) to 70, at(today, 10) to 0))
        assertEquals(65f, line[0])
        assertTrue(line[1].isNaN() && line[2].isNaN())
    }

    @Test
    fun `the usual needs seven days and holds the middle of them`() {
        val days = (1L..10L).map { today.minusDays(it) }
        // Day n beats 60 + n at noon.
        val history = rates(*days.reversed().map { at(it, 720) to 60 + (today.toEpochDay() - it.toEpochDay()).toInt() }.toTypedArray())
        val usual = DayLine.usual(days, zone, history)
        assertTrue(usual.low[144] in 62f..64f && usual.high[144] in 68f..69f, "${usual.low[144]} ${usual.high[144]}")
        assertTrue(usual.low[0].isNaN())
        assertTrue(DayLine.usual(days.take(6), zone, history).low[144].isNaN())
    }

    @Test
    fun `the rhythm of the measuring is bridged and a silence is not`() {
        fun day(vararg at: Int) = FloatArray(DayLine.STEPS) { if (it in at) 60f else Float.NaN }
        assertEquals(0, DayLine.rhythm(day(1, 2, 3, 4, 20)))
        assertEquals(1, DayLine.rhythm(day(0, 2, 4, 6, 40)))
        assertEquals(6, DayLine.rhythm(day(0, 30, 60)))
        assertEquals(0, DayLine.rhythm(day(5)))
    }
}
