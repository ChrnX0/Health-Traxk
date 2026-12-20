package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalDayWindowTest {
    @Test
    fun `calendar days follow changes in the local UTC offset`() {
        val zone = ZoneId.of("America/New_York")
        val dates = listOf(
            LocalDate.of(2026, 3, 8) to 23L,
            LocalDate.of(2026, 11, 1) to 25L,
            LocalDate.of(2026, 11, 2) to 24L,
        )
        dates.forEach { (date, expectedHours) ->
            val (start, end) = LocalDayWindow.bounds(date, zone)
            assertEquals(expectedHours * 3600, end - start)
            assertEquals(end, LocalDayWindow.bounds(date.plusDays(1), zone).first)
        }
    }
}
