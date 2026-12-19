package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepStageBoundsTest {
    @Test
    fun `clips overlaps and keeps gaps without inventing stages`() {
        val segments = listOf(
            SleepSegment(90, 120, SleepStage.LIGHT),
            SleepSegment(115, 130, SleepStage.DEEP),
            SleepSegment(125, 126, SleepStage.REM),
            SleepSegment(150, 220, SleepStage.REM),
            SleepSegment(230, 240, SleepStage.AWAKE),
        ).reversed()
        assertEquals(listOf(
            SleepSegment(100, 120, SleepStage.LIGHT),
            SleepSegment(120, 130, SleepStage.DEEP),
            SleepSegment(150, 200, SleepStage.REM),
        ), boundedSleepStages(100, 200, segments))
        assertEquals(emptyList(), boundedSleepStages(200, 100, segments))
    }
}
