package club.touchtech.openmemeband.protocol.activity

import kotlin.random.Random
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

    /** Drawn nights, measured every few seconds to every hour and with holes: the lowest median of five minutes, or of three readings, the plain way. */
    @Test
    fun `the lowest alone is the one of the whole night`() {
        val random = Random(9)
        var known = 0
        repeat(400) {
            val gap = listOf(20L, 60L, 240L, 600L, 1_800L)[random.nextInt(5)]
            val night = every(gap, random.nextInt(1 + (30_000 / gap).toInt())) { if (random.nextInt(12) == 0) 0 else random.nextInt(44, 70) }
                .filter { it.time !in start + 9_000..start + 9_000 + 1_000L * random.nextInt(9) }
            val readings = night.filter { it.value > 0 }
            val plain = readings.indices.mapNotNull { i ->
                val near = readings.drop(i).takeWhile { it.time < readings[i].time + 300 }
                val stretch = if (near.size < 3) readings.drop(i).take(3) else near
                val sorted = stretch.map { it.value }.sorted()
                if (stretch.size < 3 || stretch.last().time - stretch.first().time > 7_200) null else (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2.0
            }.minOrNull()
            val expected = if (readings.distinctBy { it.time / 3_600 }.size < NightHeart.MIN_NIGHT_HOURS) null else plain?.let { Math.round(it).toInt() }
            assertEquals(expected, NightHeart.lowest(HeartRates.of(night.map { it.time to it.value })))
            assertEquals(expected, NightHeart.compute(night, day)?.lowest)
            if (expected != null) known++
        }
        assertTrue(known in 100..350, "the draws say little: $known of 400")
    }
}
