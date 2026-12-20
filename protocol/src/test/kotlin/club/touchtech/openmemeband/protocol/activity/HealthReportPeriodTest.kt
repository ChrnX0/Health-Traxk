package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZoneOffset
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
        assertEquals(0, HealthReportPeriod.sleep(end, 1, listOf(HealthReportPeriod.Night(end, 0))).averageMinutes)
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

    @Test
    fun `source follows the longest selected night and trend ignores missing nights`() {
        val end = LocalDate.of(2026, 12, 20)
        val report = HealthReportPeriod.sleep(end, 4, listOf(
            HealthReportPeriod.Night(end.minusDays(3), 300),
            HealthReportPeriod.Night(end, 360),
            HealthReportPeriod.Night(end, 420, HealthReportPeriod.Origin.IMPORT),
        ))
        assertEquals(HealthReportPeriod.Origin.IMPORT, report.days.last().origin)
        assertEquals(HealthReportPeriod.Average(300, 1), report.earlier)
        assertEquals(HealthReportPeriod.Average(420, 1), report.recent)
        assertEquals(360, report.averageMinutes)
    }

    @Test
    fun `workout summary excludes out-of-period and invalid durations without inventing zero durations`() {
        val end = LocalDate.of(2026, 12, 20)
        val result = HealthReportPeriod.workouts(end, 7, listOf(
            HealthReportPeriod.Workout(end, 125),
            HealthReportPeriod.Workout(end.minusDays(1), null),
            HealthReportPeriod.Workout(end.minusDays(2), -1),
            HealthReportPeriod.Workout(end.minusDays(7), 900),
        ))
        assertEquals(3, result.workouts)
        assertEquals(2L, result.totalMinutes)
        assertEquals(1, result.withDuration)
    }

    @Test
    fun `sleep query includes extreme saved offsets at period boundaries`() {
        val end = LocalDate.of(2026, 12, 20)
        val first = end.minusDays(29)
        val (from, to) = HealthReportPeriod.sleepQueryBounds(end, 30)
        val earliest = first.atStartOfDay().toEpochSecond(ZoneOffset.MAX)
        val latest = end.plusDays(1).atStartOfDay().toEpochSecond(ZoneOffset.MIN) - 1
        assertTrue(earliest > from)
        assertTrue(latest < to)
        assertFailsWith<IllegalArgumentException> { HealthReportPeriod.sleepQueryBounds(end, 0) }
    }
}
