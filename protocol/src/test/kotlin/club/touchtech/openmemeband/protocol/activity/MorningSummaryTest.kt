package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class MorningSummaryTest {
    @Test
    fun `produces up to three grounded observations with evidence`() {
        val baseline = SleepBaseline(medianMinutes = 450, nights = 7)
        val timing = SleepTiming(typicalMinute = 23 * 60, usualDeviationMinutes = 20, nights = 7)
        val confidence = SleepConfidence(SleepConfidence.Level.HIGH, 96, 0, 15, 420, 40)
        // 00:00 local = 60 min late vs 23:00
        val observations = MorningSummary.build(
            recordedSleepMinutes = 390,
            sleepBaseline = baseline,
            sleepStartEpochSeconds = 0L,
            tzOffsetSeconds = 0,
            timing = timing,
            confidence = confidence,
        )
        assertEquals(3, observations.size)
        assertEquals(MorningSummary.Kind.SLEEP_SHORT, observations[0].kind)
        assertEquals(60, observations[0].primaryMinutes)
        assertEquals(390, observations[0].measuredMinutes)
        assertEquals(450, observations[0].referenceMinutes)
        assertEquals(MorningSummary.Kind.BEDTIME_LATE, observations[1].kind)
        assertEquals(60, observations[1].primaryMinutes)
        assertEquals(0, observations[1].measuredMinutes)
        assertEquals(MorningSummary.Kind.COVERAGE_GOOD, observations[2].kind)
        assertEquals(confidence.missingMinutes, observations[2].missingMinutes)
    }

    @Test
    fun `reports missing stages when recorded duration is null`() {
        val observations = MorningSummary.build(
            recordedSleepMinutes = null,
            sleepBaseline = SleepBaseline(450, 5),
            sleepStartEpochSeconds = 0L,
            tzOffsetSeconds = 0,
            timing = null,
            confidence = null,
        )
        assertEquals(1, observations.size)
        assertEquals(MorningSummary.Kind.SLEEP_MISSING, observations[0].kind)
    }
}
