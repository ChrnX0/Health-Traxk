package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BedtimeWindowTest {
    @Test
    fun `window crossing midnight retains the scheduled day`() {
        val at = ZonedDateTime.parse("2026-12-20T00:05:00-03:00[America/Sao_Paulo]")
        assertEquals(LocalDate.of(2026, 12, 19), BedtimeWindow.scheduledDay(at, 23 * 60 + 45))
        assertNull(BedtimeWindow.scheduledDay(at.plusMinutes(10), 23 * 60 + 45))
        assertNull(BedtimeWindow.scheduledDay(at.minusMinutes(25), 23 * 60 + 45))
    }
}
