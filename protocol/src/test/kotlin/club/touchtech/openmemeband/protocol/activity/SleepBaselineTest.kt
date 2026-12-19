package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepBaselineTest {
    @Test
    fun excludesUnrecordedNightsAndUsesMedian() {
        assertEquals(SleepBaseline(430, 4), SleepBaseline.from(listOf(450, null, 0, 410, 300, 600)))
    }

    @Test
    fun requiresThreeNightsWithData() {
        assertNull(SleepBaseline.from(listOf(null, 0, 380, 420)))
    }
}
