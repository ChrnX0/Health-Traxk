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
    fun `of two records of an export the one with stages stays, then the longer, whichever comes first`() {
        val staged = night.copy(rank = 0, imported = true)
        for (worse in listOf(staged.copy(end = 9 * hour, staged = false), staged.copy(start = 60), staged.copy(start = 60, end = night.end + 60))) {
            assertTrue(SleepOverlap.replaces(staged, worse), "$worse")
            assertFalse(SleepOverlap.replaces(worse, staged), "$worse")
        }
        assertFalse(SleepOverlap.replaces(staged, staged), "the same one again changes nothing")
        assertTrue(SleepOverlap.replaces(night, staged), "the band's own record is better than an export's")
    }

    @Test
    fun `time in bed without stages doesn't outweigh a staged sleep`() {
        val bed = sleep(0, 12 * hour, staged = false)
        val staged = sleep(hour, 6 * hour, rank = 3)
        assertFalse(SleepOverlap.replaces(bed, staged))
        assertTrue(SleepOverlap.replaces(staged, bed))
        assertTrue(SleepOverlap.replaces(bed, sleep(hour, 2 * hour, staged = false)))
    }

    @Test
    fun `of two bands' nights the one that felt a pulse stays, whatever the length and the source`() {
        val worn = night.copy(band = 1, pulse = true)
        for (desk in listOf(sleep(0, 8 * hour), sleep(-9 * hour, 9 * hour), sleep(hour, 7 * hour, rank = 3), sleep(2 * hour, 3 * hour)).map { it.copy(band = 2) }) {
            assertFalse(SleepOverlap.replaces(desk, worn), "$desk")
            assertTrue(SleepOverlap.replaces(worn, desk), "$desk")
        }
    }

    @Test
    fun `a pulse decides nothing between a band's own records, nor against an import`() {
        val first = night.copy(band = 1, pulse = true)
        assertTrue(SleepOverlap.replaces(sleep(300, 8 * hour).copy(band = 1), first), "the same band corrects its night")
        assertTrue(SleepOverlap.replaces(sleep(300, 8 * hour, rank = 3), first), "an import with a better source")
        assertFalse(SleepOverlap.replaces(first, sleep(300, 8 * hour, rank = 3)))
        assertTrue(SleepOverlap.replaces(sleep(300, 8 * hour).copy(band = 2, pulse = true), first), "both felt one: the later")
        assertTrue(SleepOverlap.replaces(sleep(300, 8 * hour).copy(band = 2), first.copy(pulse = false)), "neither did: the later")
    }
}
