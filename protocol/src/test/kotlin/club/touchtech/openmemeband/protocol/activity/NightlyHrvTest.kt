package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** RR intervals from the all-day sleep file and nightly RMSSD (spec-hrv-vo2-load.md §2.1, §8.3), on synthetic data. */
class NightlyHrvTest {
    private fun allDay(packets: ByteArrayOutputStream.() -> Unit) = allDaySleepFile(BED, packets)

    private fun units(vararg tens: Int) = ByteArray(tens.size) { tens[it].toByte() }

    // --- RR intervals from the sleep file ---

    @Test
    fun `rr packets give beats in ms with times from the header`() {
        val file = allDay {
            packet(0x01, BED * 1000, units(100, 104, 98))
            packet(0x0A, BED * 1000, ByteArray(4))
            // 10 s of header jitter: the running clock carries on.
            packet(0x01, (BED + 13) * 1000, units(250, 255))
            packet(0x11, BED, hexBytes("10 1E 20 3C"))
        }
        val rr = assertNotNull(SleepParsers.rrIntervals(file))
        assertContentEquals(intArrayOf(1000, 1040, 980, 2500, 2550), rr.intervalsMs)
        val t0 = BED * 1000
        assertContentEquals(longArrayOf(t0 + 1000, t0 + 2040, t0 + 3020, t0 + 5520, t0 + 8070), rr.timesMs)
        // The parser still finds the stages next to the RR packets.
        assertEquals(1, SleepParsers.parse(file)!!.value.size)
    }

    @Test
    fun `rr clock resyncs to the header after a long gap and drops beats it can't place`() {
        val file = allDay {
            packet(0x01, 0, units(100, 100)) // no usable time yet
            packet(0x01, BED * 1_000_000_000L, units(80))
            packet(0x01, (BED + 600) * 1_000_000_000L, units(90))
        }
        val rr = assertNotNull(SleepParsers.rrIntervals(file))
        assertContentEquals(intArrayOf(800, 900), rr.intervalsMs)
        assertContentEquals(longArrayOf(BED * 1000 + 800, (BED + 600) * 1000 + 900), rr.timesMs)
    }

    @Test
    fun `packet time unit is picked by size`() {
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED * 1_000_000_000L))
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED * 1_000_000L))
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED * 1000L))
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED))
        assertNull(SleepParsers.epochMillis(0))
    }

    @Test
    fun `rr intervals only come from all-day sleep files`() {
        val night = activityFile("38 C5 00 6B 04 01 0C 00", ByteArray(40))
        assertEquals(SleepParsers.SUB_NIGHT, night.id.subtype)
        assertNull(SleepParsers.rrIntervals(night))
    }

    // --- RMSSD ---

    private fun hours(n: Int) = n * 3600

    private fun night(rr: RrIntervals, seconds: Int, segments: List<SleepSegment> = emptyList()) = NightlyHrv.compute(rr, BED, BED + seconds, segments)

    /** The beats of which [keep] holds, by their place; nothing tells that others are gone but the time between them. */
    private fun RrIntervals.where(keep: (Int) -> Boolean): RrIntervals {
        val kept = (0 until size).filter(keep)
        return RrIntervals(LongArray(kept.size) { timesMs[kept[it]] }, IntArray(kept.size) { intervalsMs[kept[it]] })
    }

    /** What is read of [heart] through the band, held against the Python version of this account, which is the one that was tried on recorded nights. */
    private fun assertRead(expected: Double, heart: MadeHeart, rr: RrIntervals, within: Double, what: String) {
        val read = assertNotNull(night(rr, hours(2)).rmssdMs, what)
        assertEquals(expected, read, 1e-5, what)
        assertEquals(1.0, read / heart.rmssd, within, "$what: the heart's own is ${heart.rmssd}")
    }

    @Test
    fun `the steps in which the band keeps the beats are no heartbeat`() {
        val heart = MadeHeart(hours(2), sway = 26.0)
        assertEquals(30.008, heart.rmssd, 1e-3)
        val rr = heart.onTheBand(BED, light = 0.0)
        assertTrue(rr.intervalsMs.all { it % 40 == 0 })
        // Taken as they come they give 41.
        assertRead(29.708884, heart, rr, 0.02, "steps alone")
        val night = night(rr, hours(2))
        assertEquals(24 to 24, night.used to night.windows)
        assertEquals(night.beats, night.clean)
    }

    @Test
    fun `how far the light is off is read in the night itself`() {
        val heart = MadeHeart(hours(2), sway = 26.0)
        // Taken as they come they give 41, 45 and 51: a looser band would pass for a better night.
        for ((light, expected) in listOf(0.0 to 29.708884, 8.0 to 29.155710, 12.0 to 27.248116)) {
            assertRead(expected, heart, heart.onTheBand(BED, light), 0.10, "off by $light")
        }
    }

    @Test
    fun `steady hearts and lively ones come out as they are`() {
        val expected = listOf(13.0 to 16.431520, 17.0 to 19.288985, 22.0 to 24.470975, 35.0 to 38.427753, 50.0 to 56.630173, 70.0 to 78.172392)
        for ((sway, read) in expected) {
            val heart = MadeHeart(hours(2), sway)
            assertRead(read, heart, heart.onTheBand(BED), 0.10, "sway of $sway")
        }
    }

    @Test
    fun `fast breathing is the heart's own, and stays`() {
        for ((breath, expected) in listOf(0.40 to 35.698801, 0.45 to 37.807643, 0.49 to 39.475536)) {
            val heart = MadeHeart(hours(2), sway = 26.0, breath = breath)
            assertRead(expected, heart, heart.onTheBand(BED), 0.10, "$breath cycles to a beat")
        }
    }

    @Test
    fun `a band that writes finer steps loses less to them`() {
        for ((sway, step, expected) in listOf(Triple(8.0, 10, 8.893498), Triple(8.0, 20, 8.930603), Triple(13.0, 10, 14.376618), Triple(13.0, 20, 14.836312))) {
            val heart = MadeHeart(hours(2), sway)
            assertRead(expected, heart, heart.onTheBand(BED, light = 0.0, step = step), 0.05, "sway of $sway in steps of $step")
        }
    }

    @Test
    fun `a heart steadier than the band can tell has no number, and the night says so`() {
        val heart = MadeHeart(hours(2), sway = 4.0)
        assertEquals(4.620, heart.rmssd, 1e-3)
        for (seed in 7L..9L) {
            val night = night(heart.onTheBand(BED, seed = seed), hours(2))
            assertEquals(24, night.used)
            assertNull(night.rmssdMs, "with seed $seed")
            assertTrue(night.tooSteady)
            assertTrue(night.cleanWindows.isEmpty())
        }
        // Neither a night with a number nor one with too few beats is that.
        assertFalse(night(MadeHeart(hours(2), sway = 13.0).onTheBand(BED), hours(2)).tooSteady)
        assertFalse(night(MadeHeart(50 * 60, sway = 4.0).onTheBand(BED), hours(2)).tooSteady)
    }

    @Test
    fun `where hardly any beats follow one another the light can't be told from the heart, and there is no number`() {
        val heart = MadeHeart(hours(2), sway = 26.0)
        // By turns, three differences follow one another, and then two: one in 5 has the two before it.
        for ((gone, kept) in listOf<Pair<String, (Int) -> Boolean>>("one in 3" to { it % 3 != 0 }, "one in 4" to { it % 4 != 0 }, "by turns" to { it % 9 != 0 && it % 9 != 5 })) {
            val night = night(heart.onTheBand(BED).where(kept), hours(2))
            assertEquals(24, night.used, gone)
            assertNull(night.rmssdMs, gone)
            assertFalse(night.tooSteady, gone)
        }
        assertRead(30.735811, heart, heart.onTheBand(BED).where { it % 5 != 0 }, 0.05, "one in 5 gone")
    }

    // --- the way through the night ---

    @Test
    fun `each window is told by the quarter of an hour around it`() {
        // Between 14 and 46 ms, there and back in an hour and a half.
        val night = night(MadeHeart(90 * 60) { t -> 26 + 14 * sin(2 * PI * t / 5400) }.onTheBand(BED), 90 * 60)
        val expected = listOf(
            35.589380, 37.667429, 38.885568, 40.325161, 40.672924, 43.899845, 42.158791, 39.273107, 31.858794,
            27.796879, 22.041025, 17.537829, 12.135762, 13.785442, 15.546986, 17.076224, 18.235887, 19.638294,
        )
        assertEquals(List(18) { BED + it * 300L }, night.cleanWindows.keys.toList())
        for ((window, read) in night.cleanWindows.values.withIndex()) assertEquals(expected[window], read, 1e-5, "window $window")
        assertEquals(29.322174, night.rmssdMs!!, 1e-5)
    }

    @Test
    fun `a window steadier than the band can tell is left out, and not guessed`() {
        val night = night(MadeHeart(90 * 60) { t -> if (t in 1_800.0..<3_600.0) 6.0 else 24.0 }.onTheBand(BED), 90 * 60)
        assertEquals(18, night.used)
        assertEquals(List(18) { BED + it * 300L }.filterIndexed { window, _ -> window !in 7..10 }, night.cleanWindows.keys.toList())
        assertEquals(26.380392, night.rmssdMs!!, 1e-5)
    }

    // --- which beats and windows count ---

    @Test
    fun `beats that are missed leave no mark`() {
        val heart = MadeHeart(hours(2), sway = 26.0)
        assertRead(29.165522, heart, heart.onTheBand(BED, lost = 0.05), 0.05, "1 in 20 missed")
        assertRead(29.196112, heart, heart.onTheBand(BED, lost = 0.10), 0.05, "1 in 10 missed")
        // Never more than six differences in a row.
        assertRead(29.969897, heart, heart.onTheBand(BED).where { it % 8 != 0 }, 0.05, "every eighth gone")
    }

    @Test
    fun `out-of-range and ectopic beats are dropped`() {
        val heart = MadeHeart(hours(2), sway = 26.0)
        val beats = heart.onTheBand(BED).intervalsMs.toMutableList()
        // Every 50th beat: a missed beat (too long), a split one (too short), or a 30 % jump (ectopic).
        for (i in 50 until beats.size step 50) beats[i] = listOf(2400, 250, 1350)[(i / 50) % 3]
        val rr = beatsFrom(BED, beats)
        assertRead(30.199750, heart, rr, 0.05, "every 50th beat odd")
        assertTrue(night(rr, hours(2)).let { it.clean < it.beats })
    }

    @Test
    fun `only asleep stages count`() {
        // First hour awake and very variable, then two hours asleep and steady.
        val rr = MadeHeart(hours(3)) { t -> if (t < 3600) 100.0 else 26.0 }.onTheBand(BED)
        val segments = listOf(
            SleepSegment(BED, BED + 3600, SleepStage.AWAKE),
            SleepSegment(BED + 3600, BED + 7200, SleepStage.LIGHT),
            SleepSegment(BED + 7200, BED + 10800, SleepStage.DEEP),
        )
        val staged = night(rr, hours(3), segments)
        assertEquals(29.344450, staged.rmssdMs!!, 1e-5)
        assertEquals(24, staged.used)
        assertEquals((BED + 3600 until BED + 10800 step NightlyHrv.WINDOW_S).toList(), staged.cleanWindows.keys.toList())
        // Without stages, the awake hour joins in (a third of the windows, so the middle one hardly moves).
        val whole = night(rr, hours(3))
        assertEquals(36, whole.used)
        assertEquals(30.500719, whole.rmssdMs!!, 1e-5)
    }

    @Test
    fun `windows with too little coverage don't count`() {
        // Two minutes of beats in every five: 40 % coverage.
        val rr = MadeHeart(hours(2), sway = 26.0).onTheBand(BED)
        val night = night(rr.where { (rr.timesMs[it] / 1000 - BED) % 300 < 120 }, hours(2))
        assertEquals(24, night.windows)
        assertEquals(0, night.used)
        assertTrue(night.cleanWindows.isEmpty())
        assertNull(night.rmssdMs)
    }

    @Test
    fun `beats of which none follows another tell nothing`() {
        // Each comes 150 ms later than its interval says.
        val rr = MadeHeart(hours(2), sway = 26.0).onTheBand(BED)
        val night = night(RrIntervals(LongArray(rr.size) { rr.timesMs[it] + it * 150L }, rr.intervalsMs), hours(2))
        assertEquals(24, night.windows)
        assertEquals(0, night.used)
        assertNull(night.rmssdMs)
        assertFalse(night.tooSteady)
    }

    @Test
    fun `too few clean windows give no value`() {
        val night = night(MadeHeart(50 * 60, sway = 26.0).onTheBand(BED), hours(8))
        assertEquals(10, night.used)
        assertNull(night.rmssdMs)
    }

    @Test
    fun `the night is the middle one of its windows`() {
        // 8 windows of a heart at 25 ms and 7 of one at 69: a mean would say 45.
        val night = night(MadeHeart(75 * 60) { t -> if (t < 40 * 60) 22.0 else 60.0 }.onTheBand(BED), 75 * 60)
        assertEquals(15, night.used)
        assertEquals(30.536677, night.rmssdMs!!, 1e-5)
    }

    @Test
    fun `beats outside the session are ignored`() {
        val rr = MadeHeart(3500, sway = 26.0).onTheBand(BED - 3600)
        val night = NightlyHrv.compute(rr, BED, BED + 3600, emptyList())
        assertEquals(0, night.beats)
        assertEquals(0, night.windows)
        assertNull(night.rmssdMs)
    }

    private companion object {
        const val BED = 1_795_212_600L
    }
}
