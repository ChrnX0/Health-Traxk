package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SleepOverlapTest {
    private val hour = 3600L
    private fun sleep(from: Long, to: Long, rank: Int = 1, staged: Boolean = true) = SleepOverlap.Session(from, to, rank, staged)
    private val night = sleep(0, 8 * hour)

    @Test
    fun `a nap at the edge of a night is another sleep`() {
        val nap = sleep(8 * hour - 60, 8 * hour + 1800, rank = 2)
        assertFalse(SleepOverlap.clash(night, nap))
        assertFalse(SleepOverlap.clash(nap, night))
        assertTrue(SleepOverlap.clash(night, sleep(7 * hour, 8 * hour)))
        assertFalse(SleepOverlap.clash(night, sleep(8 * hour, 9 * hour)))
    }

    @Test
    fun `a piece never replaces a night twice as long, whatever its source`() {
        for (rank in 0..3) {
            val piece = sleep(7 * hour, 8 * hour, rank)
            assertFalse(SleepOverlap.replaces(piece, night), "rank $rank")
            assertTrue(SleepOverlap.replaces(night, piece), "rank $rank")
        }
    }

    @Test
    fun `of alike lengths the better source wins, and the later of equals`() {
        assertTrue(SleepOverlap.replaces(sleep(300, 7 * hour, rank = 3), night))
        assertFalse(SleepOverlap.replaces(night, sleep(300, 7 * hour, rank = 3)))
        assertTrue(SleepOverlap.replaces(sleep(300, 7 * hour), night))
        assertTrue(SleepOverlap.replaces(night, sleep(300, 7 * hour)))
    }

    @Test
    fun `time in bed without stages doesn't outweigh a staged sleep`() {
        val bed = sleep(0, 12 * hour, staged = false)
        val staged = sleep(hour, 6 * hour, rank = 3)
        assertFalse(SleepOverlap.replaces(bed, staged))
        assertTrue(SleepOverlap.replaces(staged, bed))
        assertTrue(SleepOverlap.replaces(bed, sleep(hour, 2 * hour, staged = false)))
    }
}
