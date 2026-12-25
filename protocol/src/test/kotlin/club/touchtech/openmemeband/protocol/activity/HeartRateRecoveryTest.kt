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
        val workout = rates(1_799L to 160, 1_855L to 133, 1_859L to 131, 1_864L to 129)
        val day = rates(1_740L to 171, 1_800L to 150, 1_860L to 120)
        assertEquals(HeartRateRecovery(160, Drop(29, exact = true), Drop(40, exact = false)), HeartRateRecovery.of(workout, day, 1_800))
    }

    @Test
    fun `a reading far from its moment is only about right too`() {
        assertEquals(Drop(29, exact = false), HeartRateRecovery.of(rates(1_780L to 160, 1_860L to 131), none, 1_800)?.oneMinute)
        assertEquals(Drop(29, exact = false), HeartRateRecovery.of(rates(1_799L to 160, 1_875L to 131), none, 1_800)?.oneMinute)
    }

    @Test
    fun `a pause right before the end is rest already, so the minutes count from the last reading of the effort`() {
        // Paused at 1,770 and ended at 1,800, with a reading a second from then on.
        val after = LongArray(150) { 1_801L + it }
        val all = HeartRates(longArrayOf(1_769, 1_770) + after, intArrayOf(159, 160) + IntArray(150) { 140 - it / 5 })
        assertEquals(HeartRateRecovery(160, Drop(25, exact = true), Drop(37, exact = true)), HeartRateRecovery.of(all, none, 1_800))
    }

    /** An effort at 160 that ends at 1,800, after which the band says every second the last of the [measured] ones, each with its moment. */
    private fun said(vararg measured: Pair<Long, Int>) =
        rates(*Array(152) { i -> (1_799L + i).let { at -> at to (measured.lastOrNull { it.first <= at }?.second ?: 160) } })

    @Test
    fun `a number said again and again counts from when it came`() {
        // Once a minute. By the end of the first one the heart is far below what the band goes on saying.
        assertEquals(
            HeartRateRecovery(160, Drop(38, exact = false), Drop(42, exact = false)),
            HeartRateRecovery.of(said(1_810L to 141, 1_870L to 122, 1_930L to 118), none, 1_800),
        )
        // Every twenty seconds, which no single number gives away.
        assertEquals(
            HeartRateRecovery(160, Drop(24, exact = false), Drop(38, exact = false)),
            HeartRateRecovery.of(said(1_812L to 150, 1_832L to 143, 1_852L to 136, 1_872L to 130, 1_892L to 126, 1_912L to 122, 1_932L to 119), none, 1_800),
        )
    }

    @Test
    fun `the number that had just come is the one of the moment, before one that comes right after`() {
        val said = said(1_830L to 140, 1_856L to 131, 1_861L to 130, 1_914L to 119, 1_921L to 118)
        assertEquals(HeartRateRecovery(160, Drop(29, exact = true), Drop(42, exact = true)), HeartRateRecovery.of(said, none, 1_800))
    }

    @Test
    fun `an even effort is no old number`() {
        val run = rates(*Array(251) { i -> (1_700L + i).let { it to if (it <= 1_800) 150 else 150 - (it - 1_800).toInt() / 3 } })
        assertEquals(HeartRateRecovery(150, Drop(20, exact = true), Drop(40, exact = true)), HeartRateRecovery.of(run, none, 1_800))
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
