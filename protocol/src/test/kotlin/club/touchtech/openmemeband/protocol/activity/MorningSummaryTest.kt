package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.usual
import kotlin.test.Test
import kotlin.test.assertEquals

class MorningSummaryTest {
    private val usualSleep = usual(NightMetric.SLEEP_MINUTES, 450.0, 30.0, nights = 40)

    private fun sleep(minutes: Int?) = MorningSummary.build(minutes, usualSleep, 0L, 0, null, null).single().kind

    @Test
    fun `produces up to three grounded observations with evidence`() {
        val timing = SleepTiming(typicalMinute = 23 * 60, usualDeviationMinutes = 20, nights = 7)
        val confidence = SleepConfidence(SleepConfidence.Level.HIGH, 96, 0, 15, 420, 40)
        // 00:00 local = 60 min late vs 23:00
        val observations = MorningSummary.build(
            recordedSleepMinutes = 390,
            usualSleep = usualSleep,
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
        assertEquals(401..499, observations[0].usualRange)
        assertEquals(40, observations[0].sampleCount)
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
            usualSleep = usualSleep,
            sleepStartEpochSeconds = 0L,
            tzOffsetSeconds = 0,
            timing = null,
            confidence = null,
        )
        assertEquals(1, observations.size)
        assertEquals(MorningSummary.Kind.SLEEP_MISSING, observations[0].kind)
    }

    @Test
    fun `only a night outside the usual range is short or long`() {
        assertEquals(MorningSummary.Kind.SLEEP_SHORT, sleep(400))
        assertEquals(MorningSummary.Kind.SLEEP_ON_TARGET, sleep(401))
        assertEquals(MorningSummary.Kind.SLEEP_ON_TARGET, sleep(499))
        assertEquals(MorningSummary.Kind.SLEEP_LONG, sleep(500))
    }

    @Test
    fun `tells only how long the night was while the usual is unknown`() {
        val told = MorningSummary.build(390, null, 0L, 0, null, null).single()
        assertEquals(MorningSummary.Kind.SLEEP_MEASURED, told.kind)
        assertEquals(390, told.measuredMinutes)
    }

    @Test
    fun `the bedtime says before which kind of day it is usual`() {
        val timing = SleepTiming(typicalMinute = 23 * 60, usualDeviationMinutes = 20, nights = 4, of = DayKind.OFF)
        // In bed at midnight.
        val bedtime = MorningSummary.build(null, null, 0L, 0, timing, null).last()
        assertEquals(MorningSummary.Kind.BEDTIME_LATE, bedtime.kind)
        assertEquals(DayKind.OFF, bedtime.usualOf)
    }
}
