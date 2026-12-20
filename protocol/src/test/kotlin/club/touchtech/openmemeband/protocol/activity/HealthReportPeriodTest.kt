package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HealthReportPeriodTest {
    @Test
    fun `distinguishes missing nights and missing duration from zero`() {
        val end = LocalDate.of(2026, 12, 20)
        val report = HealthReportPeriod.sleep(end, 3, listOf(
            HealthReportPeriod.Night(end.minusDays(1), null),
            HealthReportPeriod.Night(end, 420),
        ))
        assertFalse(report.days.first().hasNight)
        assertTrue(report.days[1].hasNight)
        assertNull(report.days[1].recordedMinutes)
        assertEquals(420, report.averageMinutes)
        assertEquals(1, report.nightsWithDuration)
        assertFailsWith<IllegalArgumentException> { HealthReportPeriod.sleep(end, 0, emptyList()) }
    }

    @Test
    fun `excluded nights are not gaps and do not contribute to averages`() {
        val end = LocalDate.of(2026, 12, 20)
        val report = HealthReportPeriod.sleep(end, 2, listOf(HealthReportPeriod.Night(end, 420)), setOf(end, end.minusDays(1)))
        assertFalse(report.days.first().omitted)
        assertTrue(report.days.last().omitted)
        assertFalse(report.days.last().hasNight)
        assertNull(report.averageMinutes)
        assertEquals(0, report.nightsWithDuration)
    }
}
