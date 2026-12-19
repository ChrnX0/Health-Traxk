package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepConfidenceTest {
    @Test
    fun `full contiguous coverage reports HIGH with zero gaps`() {
        val result = SleepConfidence.evaluate(
            sessionStart = 0,
            sessionEnd = 3600,
            stages = listOf(SleepConfidence.Span(0, 1800), SleepConfidence.Span(1800, 3600)),
            heartRateSamples = 60,
            spo2Samples = 12,
        )
        assertEquals(SleepConfidence.Level.HIGH, result.level)
        assertEquals(100, result.coveragePercent)
        assertEquals(0, result.gapCount)
        assertEquals(0, result.missingMinutes)
        assertEquals(60, result.heartRateSamples)
        assertEquals(12, result.spo2Samples)
    }

    @Test
    fun `partial coverage with leading and middle gaps reports MEDIUM`() {
        val result = SleepConfidence.evaluate(
            sessionStart = 0,
            sessionEnd = 6000,
            stages = listOf(SleepConfidence.Span(600, 3000), SleepConfidence.Span(3600, 6000)),
        )
        assertEquals(SleepConfidence.Level.MEDIUM, result.level)
        assertEquals(80, result.coveragePercent)
        assertEquals(2, result.gapCount)
        assertEquals(20, result.missingMinutes)
    }

    @Test
    fun `empty stages report NONE`() {
        val result = SleepConfidence.evaluate(sessionStart = 0, sessionEnd = 3600, stages = emptyList())
        assertEquals(SleepConfidence.Level.NONE, result.level)
        assertEquals(0, result.coveragePercent)
        assertEquals(1, result.gapCount)
        assertEquals(60, result.missingMinutes)
    }

    @Test
    fun `overlapping stages are not double counted`() {
        val result = SleepConfidence.evaluate(
            sessionStart = 0,
            sessionEnd = 3600,
            stages = listOf(SleepConfidence.Span(0, 2400), SleepConfidence.Span(1200, 3600)),
        )
        assertEquals(100, result.coveragePercent)
        assertEquals(0, result.gapCount)
        assertEquals(0, result.missingMinutes)
    }
}
