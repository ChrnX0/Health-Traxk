package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HeartRateRecoveryTest {
    @Test
    fun `computes 1-minute and 2-minute drops after peak`() {
        val samples = listOf(
            HeartRateRecovery.Sample(0, 140),
            HeartRateRecovery.Sample(60, 175),
            HeartRateRecovery.Sample(122, 150), // +62s -> drop 25 bpm
            HeartRateRecovery.Sample(178, 135), // +118s -> drop 40 bpm
        )
        val result = HeartRateRecovery.compute(samples)!!
        assertEquals(175, result.peakBpm)
        assertEquals(25, result.drop1MinBpm)
        assertEquals(40, result.drop2MinBpm)
    }

    @Test
    fun `returns null when no post-peak samples exist in window`() {
        val samples = listOf(
            HeartRateRecovery.Sample(0, 140),
            HeartRateRecovery.Sample(30, 170),
        )
        assertNull(HeartRateRecovery.compute(samples))
    }
}
