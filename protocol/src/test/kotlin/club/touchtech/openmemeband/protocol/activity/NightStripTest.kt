package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class NightStripTest {
    @Test
    fun `each column takes the stage that fills most of it`() {
        val stages = listOf(
            SleepSegment(0, 100, SleepStage.LIGHT),
            SleepSegment(100, 260, SleepStage.DEEP),
            SleepSegment(260, 300, SleepStage.REM),
            SleepSegment(300, 400, SleepStage.AWAKE),
        )
        assertEquals("ldda", NightStrip.of(0, 400, stages, columns = 4))
    }

    @Test
    fun `time without a reading is a gap, not sleep`() {
        val stages = listOf(SleepSegment(0, 100, SleepStage.SLEEPING), SleepSegment(100, 140, SleepStage.DEEP), SleepSegment(200, 300, SleepStage.REM))
        assertEquals("s-r", NightStrip.of(0, 300, stages, columns = 3))
    }

    @Test
    fun `a night with no stages has no strip`() {
        assertEquals("", NightStrip.of(0, 300, emptyList()))
        assertEquals("", NightStrip.of(300, 300, listOf(SleepSegment(0, 300, SleepStage.DEEP))))
        assertEquals(NightStrip.COLUMNS, NightStrip.of(0, 30_000, listOf(SleepSegment(0, 30_000, SleepStage.LIGHT))).length)
    }
}
