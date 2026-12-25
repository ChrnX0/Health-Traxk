package club.touchtech.openmemeband.protocol.activity

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Breathing read from the time between the beats of a night (spec-hrv-vo2-load.md §8.3), on made-up beats whose breathing is known. */
class NightBreathingTest {
    /** Whole numbers only, so that the beats come out the same as those of the Python version, which was measured against recorded breathing. */
    private class Dice(private var x: Long) {
        fun share(): Double {
            x = (x * 1_103_515_245 + 12_345) and 0x7FFF_FFFF
            return x / 2_147_483_648.0
        }

        fun normal(): Double = ((1..6).sumOf { share() } - 3) / sqrt(0.5)
    }

    /**
     * [seconds] of beats from [BED] on. Breathing, [rate] times a minute at each second, stretches and shortens the time between them by
     * [depth] ms, beside two slower sways of the heart's own. The band is up to some [error] ms off with each and misses a share of them, [lost].
     */
    private fun beats(
        seconds: Int, depth: Double = 25.0, error: Double = 0.0, lost: Double = 0.0, seed: Long = 1, base: Double = 1_000.0, rate: (Double) -> Double,
    ): RrIntervals {
        val dice = Dice(seed)
        val at = arrayListOf(0.0)
        var t = 0.0
        var phase = 0.0
        while (t < seconds) {
            val interval = base + depth * sin(phase) + 20 * sin(2 * PI * t / 25) + 40 * sin(2 * PI * t / 900)
            t += interval / 1000
            phase += 2 * PI * rate(t) / 60 * interval / 1000
            if (lost > 0 && dice.share() < lost) continue
            at += t + if (error > 0) error * dice.normal() / 1000 else 0.0
        }
        // The band writes tens of ms, and the times are their sum.
        val intervals = IntArray(at.size - 1) { floor((at[it + 1] - at[it]) * 100 + 0.5).toInt() * 10 }
        var clock = BED * 1000
        return RrIntervals(LongArray(intervals.size) { i -> clock += intervals[i]; clock }, intervals)
    }

    private fun RrIntervals.where(keep: (Long) -> Boolean): RrIntervals {
        val kept = timesMs.indices.filter { keep(timesMs[it] / 1000 - BED) }
        return RrIntervals(LongArray(kept.size) { timesMs[kept[it]] }, IntArray(kept.size) { intervalsMs[kept[it]] })
    }

    private fun night(rr: RrIntervals, seconds: Int, segments: List<SleepSegment> = emptyList()) = NightBreathing.compute(rr, BED, BED + seconds, segments)

    /** Which window of five minutes each stretch is, and its rate. */
    private fun BreathingNight.byWindow() = stretches.associate { ((it.start - BED) / 300).toInt() to it.rate }

    private fun assertRates(expected: Map<Int, Double>, night: BreathingNight) {
        assertEquals(expected.keys, night.byWindow().keys)
        for ((window, rate) in expected) assertEquals(rate, night.byWindow().getValue(window), 1e-5, "window $window")
    }

    /** Between 13 and 17 breaths a minute, there and back in an hour and a half. */
    private val wandering = { t: Double -> 15 + 2 * sin(2 * PI * t / 5400) }

    // --- the rate ---

    @Test
    fun `breathing is read from the sway it gives the beats, whatever its rate`() {
        for (rate in listOf(9, 12, 15, 18, 22, 26)) {
            val night = night(beats(HOUR) { rate.toDouble() }, HOUR)
            assertEquals(12 to 12, night.used to night.windows, "at $rate")
            assertTrue(night.stretches.all { abs(it.rate - rate) < 0.3 }, "at $rate: ${night.stretches}")
            assertEquals(rate.toDouble(), assertNotNull(night.rate), 0.2)
        }
    }

    @Test
    fun `it follows breathing that slows down and speeds up, with the errors of a wrist`() {
        val night = night(beats(5_400, error = 10.0, lost = 0.02, seed = 3, rate = wandering), 5_400)
        // As the Python version has them.
        assertRates(
            mapOf(
                0 to 15.517704, 1 to 15.999268, 2 to 16.492604, 3 to 16.819547, 4 to 16.946907, 5 to 16.803321, 6 to 16.406123, 7 to 15.826188, 8 to 15.251541,
                9 to 14.624136, 10 to 13.971142, 11 to 13.475119, 12 to 13.178597, 13 to 13.104137, 14 to 13.185745, 15 to 13.532280, 16 to 14.076249, 17 to 14.537355,
            ),
            night,
        )
        for ((window, rate) in night.byWindow()) assertEquals(wandering(window * 300 + 150.0), rate, 0.5, "window $window")
        assertEquals(listOf(14.9, 13.2, 16.8), listOf(night.rate, night.low, night.high))
    }

    @Test
    fun `a stretch whose breathing isn't clear is left out, and not guessed`() {
        val noisy = night(beats(5_400, error = 20.0, lost = 0.05, seed = 5, rate = wandering), 5_400)
        assertRates(
            mapOf(
                0 to 15.123033, 1 to 15.632786, 2 to 16.382760, 3 to 17.079336, 4 to 17.566190, 5 to 17.086055, 6 to 16.469649, 7 to 15.983292, 8 to 15.189635,
                9 to 14.563522, 10 to 14.307759, 12 to 12.918078, 13 to 12.755617, 14 to 12.885482, 15 to 13.451853,
            ),
            noisy,
        )
        assertEquals(15 to 18, noisy.used to noisy.windows)
        assertEquals(listOf(15.2, 12.9, 17.1), listOf(noisy.rate, noisy.low, noisy.high))
        // Breathing that hardly moves the pulse.
        val faint = night(beats(5_400, depth = 6.0, error = 10.0, lost = 0.02, seed = 2, rate = wandering), 5_400)
        assertRates(
            mapOf(0 to 14.876028, 10 to 14.124171, 11 to 13.875245, 12 to 12.611194, 13 to 12.310275, 14 to 12.562659, 15 to 12.959025, 17 to 14.395847),
            faint,
        )
    }

    // --- no false number ---

    @Test
    fun `beats without any breathing in them give a night no number`() {
        for (seed in listOf(1L, 11L, 12L)) {
            val night = night(beats(8 * HOUR, depth = 0.0, error = 10.0, lost = 0.02, seed = seed) { 0.0 }, 8 * HOUR)
            assertEquals(96, night.windows)
            assertTrue(night.used <= 4, "by chance, with seed $seed: ${night.stretches}")
            assertNull(night.rate)
            assertNull(night.low)
            assertNull(night.high)
        }
    }

    @Test
    fun `breathing slower than can be told gives no number`() {
        assertNull(night(beats(2 * HOUR) { 6.0 }, 2 * HOUR).rate)
    }

    @Test
    fun `a night needs six clear stretches, and a fifth of its sleep`() {
        assertNull(night(beats(1_500) { 14.0 }, 1_500).also { assertEquals(5, it.used) }.rate)
        assertEquals(14.0, night(beats(1_800) { 14.0 }, 1_800).also { assertEquals(6, it.used) }.rate!!, 0.1)
        assertEquals(MetricQuality.Grade.WEAK, NightBreathing.quality(used = 6, windows = 30).grade)
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, NightBreathing.quality(used = 6, windows = 31).grade)
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, NightBreathing.quality(used = 5, windows = 5).grade)
        assertEquals(MetricQuality.Grade.GOOD to 80, NightBreathing.quality(used = 72, windows = 90).let { it.grade to it.coveragePercent })
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, NightBreathing.quality(used = 0, windows = 0).grade)
    }

    // --- which beats count ---

    @Test
    fun `time awake doesn't count`() {
        val rr = beats(3 * HOUR, error = 5.0, seed = 4) { t -> if (t < HOUR) 24.0 else 14.0 }
        val asleep = listOf(
            SleepSegment(BED, BED + HOUR, SleepStage.AWAKE),
            SleepSegment(BED + HOUR, BED + 2 * HOUR, SleepStage.LIGHT),
            SleepSegment(BED + 2 * HOUR, BED + 3 * HOUR, SleepStage.DEEP),
        )
        val night = night(rr, 3 * HOUR, asleep)
        assertEquals(24 to 24, night.used to night.windows)
        assertEquals((12..35).toSet(), night.byWindow().keys)
        assertEquals(listOf(14.0, 13.9, 14.0), listOf(night.rate, night.low, night.high))
        // Without stages nobody knows, and the whole session counts.
        assertEquals(36, night(rr, 3 * HOUR).windows)
    }

    @Test
    fun `beats before and after the sleep are left out`() {
        val rr = beats(3 * HOUR) { t -> if (t < HOUR || t >= 2 * HOUR) 22.0 else 14.0 }
        val night = NightBreathing.compute(rr, BED + HOUR, BED + 2 * HOUR, emptyList())
        assertEquals(12, night.windows)
        assertTrue(night.stretches.all { abs(it.rate - 14) < 0.3 }, "${night.stretches}")
        assertEquals(BED + HOUR to BED + HOUR + 300, night.stretches.first().let { it.start to it.end })
        assertEquals(BreathingNight(null, null, null, windows = 0, used = 0), NightBreathing.compute(rr, BED + 4 * HOUR, BED + 5 * HOUR, emptyList()))
    }

    @Test
    fun `five minutes with two of beats are too little to read`() {
        val holed = night(beats(2 * HOUR) { 14.0 }.where { it % 300 < 120 }, 2 * HOUR)
        assertEquals(0 to 24, holed.used to holed.windows)
        assertNull(holed.rate)
    }

    @Test
    fun `an hour without beats parts the night, and what is around it is read`() {
        val holed = night(beats(3 * HOUR) { t -> if (t < 1.5 * HOUR) 12.0 else 18.0 }.where { it !in HOUR until 2 * HOUR }, 3 * HOUR)
        assertEquals(24 to 24, holed.used to holed.windows)
        assertEquals((0..11) + (24..35), holed.byWindow().keys.toList())
        assertTrue(holed.byWindow().all { (window, rate) -> abs(rate - if (window < 12) 12 else 18) < 0.3 }, "${holed.stretches}")
    }

    // --- the night in one line ---

    @Test
    fun `the last stretch ends with the sleep`() {
        val night = night(beats(3_500) { 14.0 }, 3_500)
        assertEquals(12, night.windows)
        assertEquals(BED + 3_300 to BED + 3_500, night.stretches.last().let { it.start to it.end })
    }

    @Test
    fun `a few odd stretches don't stretch the range`() {
        val night = night(beats(3 * HOUR) { t -> if (t in 5_100.0..5_700.0) 20.0 else 14.0 }, 3 * HOUR)
        assertTrue(night.stretches.maxOf { it.rate } > 19, "${night.stretches}")
        assertEquals(listOf(14.0, 14.0, 14.0), listOf(night.rate, night.low, night.high).map { floor(it!! + 0.5) })
    }

    private companion object {
        const val BED = 1_795_212_600L
        const val HOUR = 3_600
    }
}
