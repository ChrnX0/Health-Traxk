package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery.Sample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HeartRateRecoveryTest {
    @Test
    fun `counts from the end of the workout, not from a peak in the middle`() {
        val samples = listOf(Sample(300, 182), Sample(360, 179), Sample(1_795, 160), Sample(1_860, 131), Sample(1_925, 112))
        assertEquals(HeartRateRecovery(160, 29, 48), HeartRateRecovery.compute(samples, 1_800))
    }

    @Test
    fun `needs a reading at the end and one after it`() {
        assertNull(HeartRateRecovery.compute(listOf(Sample(300, 182), Sample(360, 150), Sample(1_795, 160)), 1_800))
        assertNull(HeartRateRecovery.compute(listOf(Sample(1_700, 160), Sample(1_860, 131)), 1_800))
    }

    @Test
    fun `a heart rate that rose is not a recovery`() {
        assertNull(HeartRateRecovery.compute(listOf(Sample(1_800, 120), Sample(1_860, 125)), 1_800))
    }
}
