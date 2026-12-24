package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery.Drop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HeartRateRecoveryTest {
    private fun rates(vararg readings: Pair<Long, Int>) = HeartRates.of(readings.toList())
    private val none = rates()

    @Test
    fun `counts from the end of the workout, not from a peak in the middle`() {
        val workout = rates(300L to 182, 360L to 179, 1_796L to 160, 1_860L to 131, 1_921L to 112)
        assertEquals(HeartRateRecovery(160, Drop(29, exact = true), Drop(48, exact = true)), HeartRateRecovery.of(workout, none, 1_800))
    }

    @Test
    fun `the reading of a minute was made somewhere in it, so what it gives is only about right`() {
        // Made on average 30 s into each minute: 20 s before the end, 40 s after it and 100 s after it.
        val day = rates(1_740L to 160, 1_800L to 135, 1_860L to 115)
        assertEquals(HeartRateRecovery(160, Drop(25, exact = false), Drop(45, exact = false)), HeartRateRecovery.of(none, day, 1_790))
    }

    @Test
    fun `what was read to the second goes before the minute`() {
        val workout = rates(1_797L to 160, 1_855L to 133, 1_859L to 131, 1_864L to 129)
        val day = rates(1_740L to 171, 1_800L to 150, 1_860L to 120)
        assertEquals(HeartRateRecovery(160, Drop(29, exact = true), Drop(40, exact = false)), HeartRateRecovery.of(workout, day, 1_800))
    }

    @Test
    fun `a reading far from its moment is only about right too`() {
        assertEquals(Drop(29, exact = false), HeartRateRecovery.of(rates(1_780L to 160, 1_860L to 131), none, 1_800)?.oneMinute)
        assertEquals(Drop(29, exact = false), HeartRateRecovery.of(rates(1_799L to 160, 1_875L to 131), none, 1_800)?.oneMinute)
    }

    @Test
    fun `needs a reading at the end and one after it`() {
        assertNull(HeartRateRecovery.of(rates(300L to 182, 360L to 150, 1_795L to 160), none, 1_800))
        assertNull(HeartRateRecovery.of(rates(1_700L to 160, 1_860L to 131), none, 1_800))
    }

    @Test
    fun `a heart rate that rose is not a recovery`() {
        assertNull(HeartRateRecovery.of(rates(1_800L to 120, 1_860L to 125), none, 1_800))
        val later = assertNotNull(HeartRateRecovery.of(rates(1_800L to 120, 1_860L to 125, 1_920L to 110), none, 1_800))
        assertNull(later.oneMinute)
        assertEquals(Drop(10, exact = true), later.twoMinutes)
    }
}
