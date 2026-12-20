package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SleepStageHeartRateTest {
    @Test
    fun `computes median bpm per stage and counts samples`() {
        val stages = listOf(
            SleepStageHeartRate.StageSpan(0, 600, SleepStage.DEEP),
            SleepStageHeartRate.StageSpan(600, 1200, SleepStage.REM),
            SleepStageHeartRate.StageSpan(1200, 1800, SleepStage.AWAKE),
        )
        val samples = listOf(
            SleepReading(60, 50),
            SleepReading(180, 52),
            SleepReading(300, 58),
            SleepReading(660, 62),
            SleepReading(900, 66),
            SleepReading(1500, 80),
            SleepReading(2400, 95), // outside any stage
        )
        val stats = SleepStageHeartRate.compute(stages, samples)
        assertEquals(3, stats.size)
        assertEquals(SleepStage.DEEP, stats[0].stage)
        assertEquals(52, stats[0].medianBpm)
        assertEquals(3, stats[0].sampleCount)
        assertEquals(SleepStage.REM, stats[1].stage)
        assertEquals(64, stats[1].medianBpm)
        assertEquals(2, stats[1].sampleCount)
        assertEquals(SleepStage.AWAKE, stats[2].stage)
        assertEquals(80, stats[2].medianBpm)
        assertEquals(1, stats[2].sampleCount)
    }

    @Test
    fun `returns empty when stages or samples are missing`() {
        assertTrue(SleepStageHeartRate.compute(emptyList(), listOf(SleepReading(10, 60))).isEmpty())
        assertTrue(
            SleepStageHeartRate.compute(
                listOf(SleepStageHeartRate.StageSpan(0, 60, SleepStage.LIGHT)),
                emptyList(),
            ).isEmpty(),
        )
    }
}
