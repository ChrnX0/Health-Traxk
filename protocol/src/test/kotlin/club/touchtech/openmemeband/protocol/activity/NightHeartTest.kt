package club.touchtech.openmemeband.protocol.activity

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class NightHeartTest {
    private val start = 1_795_212_000L

    private fun every(seconds: Long, count: Int, from: Long = start, value: (Int) -> Int) =
        List(count) { SleepReading(from + it * seconds, value(it)) }

    private val day = every(60, 960, start - NightHeart.DAY_S) { 80 }

    @Test
    fun `one low reading is not the lowest rate, a held one is`() {
        val night = every(60, 480) { if (it == 100) 38 else if (it in 300..309) 50 else 60 }
        val heart = NightHeart.compute(night, day)!!
        assertEquals(50, heart.lowest)
        assertTrue(heart.lowestAt in start + 300 * 60..start + 309 * 60)
    }

    @Test
    fun `one odd low reading changes nothing, however often the band measures`() {
        listOf(60L to 480, 600L to 48, 1_800L to 16).forEach { (gap, count) ->
            assertEquals(60, NightHeart.compute(every(gap, count) { if (it == count / 2) 35 else 60 }, day)!!.lowest)
        }
    }

    @Test
    fun `the drop is measured against the day before`() {
        val heart = NightHeart.compute(every(60, 480) { 60 }, day)!!
        assertEquals(25.0, heart.dropPercent!!, 0.01)
        assertEquals(-12.5, NightHeart.compute(every(60, 480) { 90 }, day)!!.dropPercent!!, 0.01)
    }

    @Test
    fun `an hour measured more often doesn't weigh more`() {
        val base = start / 3600 * 3600
        val waking = every(600, 60, base - 40_000) { 70 } + every(1, 3_600, base) { 130 }
        val quiet = waking.filter { it.value == 70 }.distinctBy { it.time / 3600 }.size
        assertEquals((quiet * 70 + 130.0) / (quiet + 1), NightHeart.compute(every(60, 480) { 60 }, waking)!!.dayAverage!!, 0.01)
    }

    @Test
    fun `sparse readings still give a low`() {
        val heart = NightHeart.compute(every(1_800, 16) { 60 - it }, emptyList())!!
        assertEquals(46, heart.lowest)
        assertEquals(start + 14 * 1_800, heart.lowestAt)
        assertNull(heart.dropPercent, "no day to compare with")
    }

    @Test
    fun `too few hours say nothing`() {
        assertNull(NightHeart.compute(every(60, 100, start / 3600 * 3600) { 60 }, day))
        assertNull(NightHeart.compute(emptyList(), day))
        assertNull(NightHeart.compute(every(60, 480) { 60 }, every(60, 200, start / 3600 * 3600 - 18_000) { 80 })!!.dayAverage)
    }
}
