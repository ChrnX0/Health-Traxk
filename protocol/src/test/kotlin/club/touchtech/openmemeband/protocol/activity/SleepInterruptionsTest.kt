package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepInterruptionsTest {
    @Test
    fun `separates awakenings, off-wrist segments, and missing-sample gaps`() {
        val result = SleepInterruptions.analyze(
            sessionStart = 0L,
            sessionEnd = 600L,
            stages = listOf(
                SleepInterruptions.StageSpan(0L, 120L, SleepStage.LIGHT),
                SleepInterruptions.StageSpan(120L, 180L, SleepStage.AWAKE),
                SleepInterruptions.StageSpan(180L, 240L, SleepStage.AWAKE), // contiguous -> same awakening
                SleepInterruptions.StageSpan(360L, 480L, SleepStage.OUT_OF_BED), // 120s gap before it
                SleepInterruptions.StageSpan(480L, 540L, SleepStage.DEEP), // 60s trailing gap
            ),
        )
        assertEquals(1, result.awakeCount)
        assertEquals(2, result.awakeMinutes)
        assertEquals(1, result.offWristCount)
        assertEquals(2, result.offWristMinutes)
        assertEquals(2, result.gapCount)
        assertEquals(3, result.gapMinutes)
    }

    @Test
    fun `reports full session gap when stages are empty`() {
        val result = SleepInterruptions.analyze(0L, 300L, emptyList())
        assertEquals(0, result.awakeCount)
        assertEquals(0, result.offWristCount)
        assertEquals(1, result.gapCount)
        assertEquals(5, result.gapMinutes)
    }
}
