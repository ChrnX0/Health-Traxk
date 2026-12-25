package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepStageAveragesTest {
    @Test
    fun `missing or invalid stages never count as zero`() {
        val complete = SleepStageMinutes(60, 240, 80, 0)
        val missing = SleepStageMinutes(null, 200, 60, 10)
        val invalid = SleepStageMinutes(-1, 100, 60, 10)
        assertEquals(SleepStageAverages(60, 240, 80, 0, 1), SleepStageAverages.from(listOf(complete, missing, invalid)))
        assertEquals(SleepStageAverages(70, 220, 90, 5, 2), SleepStageAverages.from(listOf(
            complete, SleepStageMinutes(80, 200, 100, 10), missing,
        )))
        assertNull(SleepStageAverages.from(listOf(missing, invalid)))
    }

    @Test
    fun `the average night has the average of each stage`() {
        assertEquals(SleepStageMinutes(70, 220, 90, 5), SleepStageAverages(70, 220, 90, 5, 2).each)
    }

    @Test
    fun `half a minute is rounded up as in every other average`() {
        val nights = listOf(SleepStageMinutes(100, 200, 100, 10), SleepStageMinutes(101, 203, 101, 11))
        assertEquals(SleepStageAverages(101, 202, 101, 11, 2), SleepStageAverages.from(nights))
    }
}
