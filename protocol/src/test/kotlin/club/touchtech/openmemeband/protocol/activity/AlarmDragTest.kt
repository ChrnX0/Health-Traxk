package club.touchtech.openmemeband.protocol.activity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId

class AlarmDragTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 12, 22)
    private fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    private val tomorrow = day.plusDays(1)
    private val evening = at(day, 21)

    @Test
    fun `an alarm moves in five minutes and lands on the grid`() {
        val ring = at(tomorrow, 6, 23)
        assertEquals(ring, AlarmDrag.move(ring, 0, evening, zone))
        assertEquals(at(tomorrow, 6, 25), AlarmDrag.move(ring, 1, evening, zone))
        assertEquals(at(tomorrow, 5, 50), AlarmDrag.move(ring, -6, evening, zone))
    }

    @Test
    fun `it stays on its day, before noon, and still to come`() {
        val ring = at(tomorrow, 6)
        assertEquals(at(tomorrow, 11, 55), AlarmDrag.move(ring, 500, evening, zone))
        assertEquals(at(tomorrow, 0), AlarmDrag.move(ring, -500, evening, zone))
        assertEquals(at(tomorrow, 5, 15), AlarmDrag.move(ring, -500, at(tomorrow, 5, 2), zone))
        assertEquals(at(day, 23, 55), AlarmDrag.move(at(day, 22), 500, evening, zone))
    }

    @Test
    fun `sleep counts from the usual bedtime, or from now once it has passed`() {
        val ring = at(tomorrow, 6)
        assertEquals(400, AlarmDrag.sleep(ring, 23 * 60 + 20, evening, zone))
        assertEquals(330, AlarmDrag.sleep(ring, 30, evening, zone))
        assertEquals(300, AlarmDrag.sleep(ring, 30, at(tomorrow, 1), zone))
        assertNull(AlarmDrag.sleep(ring, null, evening, zone))
    }
}
