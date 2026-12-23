package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Movement and breathing from the all-day sleep file's 0x00 and 0x0A packets (spec-activity-sleep-workouts.md §2.5). */
class SleepMotionTest {
    private fun night(packets: ByteArrayOutputStream.() -> Unit) = assertNotNull(SleepParsers.motion(allDaySleepFile(BED, packets)))

    /** The 0x00 packet of the ten minutes that end at [end]: [code] in the seconds of [moving], still in the others. */
    private fun ByteArrayOutputStream.motion(end: Long, vararg moving: IntRange, code: Int = 1) {
        val codes = IntArray(600) { s -> if (moving.any { s in it }) code else 2 }
        packet(0x00, end * 1_000_000_000L, ByteArray(150) { i -> (0..3).fold(0) { byte, k -> byte shl 2 or codes[i * 4 + k] }.toByte() })
    }

    /** A 0x0A packet with one record for each second of its ten minutes and the rate taken then. */
    private fun ByteArrayOutputStream.breaths(end: Long, vararg readings: Pair<Int, Int>) = packet(
        0x0A, end * 1_000_000_000L,
        readings.flatMap { (second, rate) -> listOf(second and 0xFF, rate, 0x2C, (second shr 8 shl 4) or 1).map { it.toByte() } }.toByteArray(),
    )

    private fun still(start: Long, end: Long) = MotionStretch(BED + start, BED + end, moving = false)
    private fun moving(start: Long, end: Long) = MotionStretch(BED + start, BED + end, moving = true)
    private fun breathing(start: Long, end: Long, rate: Int) = BreathingStretch(BED + start, BED + end, rate)

    // --- movement ---

    @Test
    fun `a packet tells second by second of the ten minutes before it`() {
        assertEquals(listOf(still(0, 100), moving(100, 103), still(103, 600)), night { motion(BED + 600, 100..102) }.stretches)
    }

    @Test
    fun `both codes that aren't stillness are movement`() {
        val codes = ByteArray(150) { 0b10_10_10_10.toByte() }.also { it[1] = 0b10_00_01_10.toByte() }
        assertEquals(listOf(still(0, 5), moving(5, 7), still(7, 600)), night { packet(0x00, BED + 600, codes) }.stretches)
    }

    @Test
    fun `stillness goes on from one packet into the next, though their times wander by two seconds`() {
        val whole = night {
            motion(BED + 600)
            motion(BED + 1_202)
            motion(BED + 1_800, 599..599)
        }
        assertEquals(listOf(still(0, 1_799), moving(1_799, 1_800)), whole.stretches)
    }

    @Test
    fun `a packet that never came is a hole, not stillness`() {
        val holed = night {
            motion(BED + 600)
            motion(BED + 1_800)
        }
        assertEquals(listOf(still(0, 600), still(1_200, 1_800)), holed.stretches)
        val late = night {
            motion(BED + 600)
            motion(BED + 1_203)
        }
        assertEquals(listOf(still(0, 600), still(603, 1_203)), late.stretches, "three seconds are more than its time wanders")
    }

    @Test
    fun `a packet dated just short of a second is of that second`() {
        val short = night { packet(0x00, (BED + 600) * 1_000_000_000L - 1_000_000, ByteArray(150) { 0b10_10_10_10.toByte() }) }
        assertEquals(listOf(still(0, 600)), short.stretches)
    }

    @Test
    fun `the order of the packets and one sent twice change nothing`() {
        val mixed = night {
            motion(BED + 1_200, 0..9)
            motion(BED + 600)
            motion(BED + 1_200, 0..9)
        }
        assertEquals(listOf(still(0, 600), moving(600, 610), still(610, 1_200)), mixed.stretches)
    }

    @Test
    fun `a code nobody has seen is neither stillness nor movement`() {
        assertEquals(listOf(still(0, 100), still(200, 600)), night { motion(BED + 600, 100..199, code = 3) }.stretches)
    }

    @Test
    fun `packets that can't be placed or have another size are left out`() {
        val odd = night {
            packet(0x00, 0, ByteArray(150))
            packet(0x00, (BED + 600) * 1_000_000_000L, ByteArray(40))
            packet(0x00, (BED + 1_200) * 1_000_000_000L, ByteArray(151))
        }
        assertEquals(emptyList(), odd.stretches)
    }

    // --- breathing ---

    @Test
    fun `a breathing reading speaks for the still time that ended there`() {
        // The band writes it down a second after the movement begins, seldom a second before.
        val found = night {
            motion(BED + 600, 100..101, 400..400)
            breaths(BED + 600, 101 to 14, 399 to 17)
        }
        assertEquals(listOf(breathing(0, 100, 14), breathing(102, 400, 17)), found.breathing)
    }

    @Test
    fun `the still time of a reading can have begun packets before`() {
        val found = night {
            motion(BED + 600, 0..9)
            motion(BED + 1_200)
            motion(BED + 1_800, 300..300)
            breaths(BED + 1_800, 301 to 13)
        }
        assertEquals(listOf(breathing(10, 1_500, 13)), found.breathing)
    }

    @Test
    fun `the order of the readings and a packet sent twice change nothing`() {
        val mixed = night {
            motion(BED + 600, 300..300)
            motion(BED + 1_200, 300..300)
            breaths(BED + 1_200, 301 to 15)
            breaths(BED + 600, 301 to 14)
            breaths(BED + 1_200, 301 to 15)
        }
        assertEquals(listOf(breathing(0, 300, 14), breathing(301, 900, 15)), mixed.breathing)
    }

    @Test
    fun `between two movements a second apart, the reading is of the longer stillness`() {
        // Movement, one second still, movement again: the reading at 101 touches the end of both.
        val found = night {
            motion(BED + 600, 100..100, 102..102)
            breaths(BED + 600, 101 to 15)
        }
        assertEquals(listOf(breathing(0, 100, 15)), found.breathing)
    }

    @Test
    fun `a reading without its still time, or that can't be right, is left out`() {
        val found = night {
            motion(BED + 600, 100..100, 200..200, 300..300)
            breaths(BED + 600, 101 to 0, 201 to 90, 250 to 14)
            // No record of movement for these ten minutes.
            breaths(BED + 1_200, 50 to 14)
        }
        assertEquals(emptyList(), found.breathing)
    }

    @Test
    fun `only all-day sleep files have them`() {
        assertNull(SleepParsers.motion(activityFile("38 C5 00 6B 04 01 0C 00", ByteArray(40))))
        val without = night { packet(0x01, BED * 1_000_000_000L, ByteArray(1) { 100 }) }
        assertEquals(emptyList(), without.stretches)
        assertEquals(emptyList(), without.breathing)
    }

    // --- the night's breathing ---

    @Test
    fun `each stretch counts for as long as it lasted`() {
        val night = NightBreathing.compute(listOf(breathing(0, 1_800, 14), breathing(1_900, 2_500, 18)), BED, BED + 3_600)
        assertEquals(NightBreathing(average = 15.0, low = 14, high = 18, seconds = 2_400), night)
    }

    @Test
    fun `a stretch of less than a minute is too short to count breaths in`() {
        val short = breathing(2_000, 2_059, 30)
        val enough = breathing(2_100, 2_160, 20)
        assertEquals(NightBreathing(14.0, 14, 14, 1_800), NightBreathing.compute(listOf(breathing(0, 1_800, 14), short), BED, BED + 3_600))
        assertEquals(20, NightBreathing.compute(listOf(breathing(0, 1_800, 14), enough), BED, BED + 3_600)!!.high)
    }

    @Test
    fun `only the time inside the night counts, though the stretch is judged whole`() {
        val before = breathing(-600, 30, 18)
        val after = breathing(3_570, 4_000, 18)
        val night = NightBreathing.compute(listOf(before, breathing(100, 1_840, 14), after, breathing(5_000, 9_000, 25)), BED, BED + 3_600)
        assertEquals(NightBreathing(average = 14.1, low = 14, high = 18, seconds = 1_800), night)
    }

    @Test
    fun `less than half an hour measured says nothing of a night`() {
        assertNull(NightBreathing.compute(listOf(breathing(0, 1_799, 14)), BED, BED + 3_600))
        assertEquals(1_800, NightBreathing.compute(listOf(breathing(0, 1_800, 14)), BED, BED + 3_600)?.seconds)
        assertNull(NightBreathing.compute(emptyList(), BED, BED + 3_600))
    }

    @Test
    fun `a night measured for less than a fifth of its length gets no number`() {
        val hour = listOf(breathing(0, 3_600, 14))
        assertEquals(14.0, NightBreathing.compute(hour, BED, BED + 5 * 3_600)!!.average)
        assertNull(NightBreathing.compute(hour, BED, BED + 5 * 3_600 + 60))
    }

    @Test
    fun `the seal is how much of the sleep the breaths were counted in`() {
        fun seal(seconds: Int, hours: Int) = NightBreathing.quality(seconds, BED, BED + hours * 3_600L)
        assertEquals(MetricQuality.Grade.GOOD to 80, seal(23_040, 8).let { it.grade to it.coveragePercent })
        assertEquals(MetricQuality.Grade.FAIR to 79, seal(23_000, 8).let { it.grade to it.coveragePercent })
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, seal(NightBreathing.MIN_S - 1, 1).grade, "half an hour at least")
    }

    // --- the night's movement ---

    @Test
    fun `movements less than half a minute apart are one`() {
        val stretches = listOf(still(0, 100), moving(100, 102), still(102, 131), moving(131, 132), still(132, 162), moving(162, 170), still(170, 3_600))
        assertEquals(NightMotion(seconds = 3_600, moving = 11, moves = 2, longestStill = 3_430), NightMotion.compute(stretches, BED, BED + 3_600))
    }

    @Test
    fun `movement and stillness are cut at the ends of the night`() {
        val stretches = listOf(still(-900, -10), moving(-10, 5), still(5, 3_590), moving(3_590, 3_700), still(3_700, 9_000))
        assertEquals(NightMotion(seconds = 3_600, moving = 15, moves = 2, longestStill = 3_585), NightMotion.compute(stretches, BED, BED + 3_600))
    }

    @Test
    fun `a hole in the record is neither, and a night without any record says nothing`() {
        val holed = listOf(still(0, 600), still(1_200, 1_800))
        assertEquals(NightMotion(seconds = 1_200, moving = 0, moves = 0, longestStill = 600), NightMotion.compute(holed, BED, BED + 3_600))
        assertNull(NightMotion.compute(holed, BED + 7_200, BED + 10_800))
    }

    @Test
    fun `how often someone moves is by the hour that was measured`() {
        assertEquals(6.0, NightMotion(seconds = 7_200, moving = 40, moves = 12, longestStill = 900).perHour)
    }

    @Test
    fun `a night slept in two goes adds up`() {
        val evening = NightMotion(seconds = 7_200, moving = 40, moves = 12, longestStill = 900)
        val morning = NightMotion(seconds = 3_600, moving = 10, moves = 3, longestStill = 1_500)
        assertEquals(NightMotion(seconds = 10_800, moving = 50, moves = 15, longestStill = 1_500), evening + morning)
    }

    @Test
    fun `its seal is how much of the sleep has a record of movement`() {
        fun seal(seconds: Int, length: Long) = NightMotion.quality(seconds, length).let { it.grade to it.coveragePercent }
        assertEquals(MetricQuality.Grade.GOOD to 80, seal(23_040, 28_800))
        assertEquals(MetricQuality.Grade.FAIR to 79, seal(23_000, 28_800))
        assertEquals(MetricQuality.Grade.GOOD to 100, seal(1_800, 1_800))
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, seal(1_799, 1_799).first, "half an hour at least")
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, seal(0, 0).first)
    }

    @Test
    fun `the longest time still says when it was, as far as it was in the night`() {
        val stretches = listOf(still(-3_600, 500), moving(500, 502), still(502, 1_502), moving(1_502, 1_503), still(1_503, 9_000))
        assertEquals(still(502, 1_502), stretches.stillest(BED, BED + 2_000))
        assertEquals(still(1_503, 3_600), stretches.stillest(BED, BED + 3_600))
        assertNull(listOf(moving(0, 60)).stillest(BED, BED + 3_600))
    }

    // --- its chart ---

    private fun bar(start: Long, end: Long, moving: Int?) = MotionBar(BED + start, BED + end, moving)

    @Test
    fun `a bar is five minutes of the clock with the seconds of movement in them`() {
        val stretches = listOf(still(0, 350), moving(350, 352), still(352, 590), moving(590, 605), still(605, 1_000))
        assertEquals(
            listOf(bar(100, 300, 0), bar(300, 600, 12), bar(600, 900, 5), bar(900, 1_000, 0)),
            motionBars(stretches, BED + 100, BED + 1_000),
        )
    }

    @Test
    fun `stillness is one bar however long, and movement never is`() {
        val stretches = listOf(still(0, 910), moving(910, 912), still(912, 1_210), moving(1_210, 1_212), still(1_212, 3_600))
        assertEquals(
            listOf(bar(0, 900, 0), bar(900, 1_200, 2), bar(1_200, 1_500, 2), bar(1_500, 3_600, 0)),
            motionBars(stretches, BED, BED + 3_600),
        )
    }

    @Test
    fun `what wasn't recorded isn't called stillness`() {
        val holed = listOf(still(0, 600), still(1_300, 1_800))
        assertEquals(
            listOf(bar(0, 600, 0), bar(600, 1_200, null), bar(1_200, 1_800, 0), bar(1_800, 3_000, null)),
            motionBars(holed, BED, BED + 3_000),
        )
        assertEquals(emptyList(), motionBars(holed, BED, BED))
    }

    @Test
    fun `half a bar on record is enough to call it still, and any movement seen is shown`() {
        assertEquals(listOf(bar(0, 300, 0)), motionBars(listOf(still(0, 150)), BED, BED + 300))
        assertEquals(listOf(bar(0, 300, null)), motionBars(listOf(still(0, 149)), BED, BED + 300))
        assertEquals(listOf(bar(0, 300, 3)), motionBars(listOf(still(0, 5), moving(5, 8)), BED, BED + 300))
    }

    private companion object {
        const val BED = 1_795_212_600L
    }
}
