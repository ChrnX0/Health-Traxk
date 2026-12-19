package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepTimelineTest {
    @Test
    fun uncoveredIntervalsStayEmpty() {
        val segments = listOf(
            SleepSegment(10, 20, SleepStage.DEEP),
            SleepSegment(30, 40, SleepStage.REM),
        )
        assertEquals(listOf(null, SleepStage.DEEP, null, SleepStage.REM), sleepTimeline(segments, 0, 40, 4))
    }

    @Test
    fun bucketUsesTheLongestRecordedOverlap() {
        val segments = listOf(
            SleepSegment(0, 4, SleepStage.DEEP),
            SleepSegment(4, 10, SleepStage.LIGHT),
        )
        assertEquals(listOf(SleepStage.LIGHT), sleepTimeline(segments, 0, 10, 1))
    }
}
