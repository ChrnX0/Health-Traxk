package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SocialJetLagTest {
    private val day = 86_400L

    /** A night that begins [start] minutes after midnight (negative: the evening before) and lasts [length]. */
    private fun night(index: Int, start: Int, length: Int, free: Boolean, offset: Int = -10_800) =
        SocialJetLag.Night(index * day + start * 60L - offset, index * day + (start + length) * 60L - offset, offset, free)

    private fun weeks(work: Pair<Int, Int>, free: Pair<Int, Int>) = List(28) {
        val isFree = it % 7 >= 5
        val (start, length) = if (isFree) free else work
        night(it, start, length, isFree)
    }

    @Test
    fun `later and longer on free days counts by when sleep begins`() {
        // 23:00-06:00 on working days, 00:30-09:30 on free ones.
        val lag = assertNotNull(SocialJetLag.of(weeks(-60 to 420, 30 to 540)))
        assertEquals(150, lag.midpointMinutes)
        assertEquals(90, lag.correctedMinutes)
        assertEquals(2 * 60 + 30, lag.workMidpoint)
        assertEquals(5 * 60, lag.freeMidpoint)
        // The free midpoint less half of what free days have over the week's average (540 - 454.3).
        assertEquals(257, lag.chronotypeMidpoint)
        assertEquals(20 to 8, lag.workNights to lag.freeNights)
    }

    @Test
    fun `longer on working days counts by when sleep ends`() {
        // 22:00-07:00 working, 01:00-08:00 free.
        assertEquals(60, SocialJetLag.of(weeks(-120 to 540, 60 to 420))?.correctedMinutes)
    }

    @Test
    fun `the same hours give zero and earlier free days are negative`() {
        assertEquals(0, SocialJetLag.of(weeks(-60 to 480, -60 to 480))?.correctedMinutes)
        assertEquals(-60, SocialJetLag.of(weeks(0 to 480, -60 to 480))?.correctedMinutes)
    }

    @Test
    fun `nights in another time zone are left out`() {
        val home = weeks(-60 to 420, 30 to 540)
        val away = List(6) { night(40 + it, 300, 480, it % 2 == 0, offset = 7200) }
        assertEquals(SocialJetLag.of(home)?.correctedMinutes, SocialJetLag.of(home + away)?.correctedMinutes)
    }

    @Test
    fun `too few nights of a kind give nothing`() {
        val all = weeks(-60 to 420, 30 to 540)
        assertNull(SocialJetLag.of(all.filter { !it.free } + all.filter { it.free }.take(3)))
        assertNull(SocialJetLag.of(emptyList()))
    }

    @Test
    fun `the figure is the distance between the bedtimes given with it`() {
        val lag = assertNotNull(SocialJetLag.of(weeks(-12 to 420, 12 to 540)))
        assertEquals(24, lag.correctedMinutes)
        assertEquals(23 * 60 + 48 to 12, lag.workBedtime to lag.freeBedtime)
        assertEquals(6 * 60 + 48 to 9 * 60 + 12, lag.workWake to lag.freeWake)
    }
}
