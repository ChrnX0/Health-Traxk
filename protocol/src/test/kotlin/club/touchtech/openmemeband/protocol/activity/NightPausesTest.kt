package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.Span
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sign of pauses in breathing, read from the beats of a night (spec-hrv-vo2-load.md §8.4), on made-up beats whose pauses are known. */
class NightPausesTest {
    /** Where the heart is on its way through a pause and the breaths after it: 1 at its slowest, as the air comes back, and -1 at its fastest, some seconds later. */
    private fun swing(way: Double) = when {
        way < 0.6 -> way / 0.6
        way < 0.75 -> 1 - 2 * (way - 0.6) / 0.15
        else -> -1 + (way - 0.75) / 0.25
    }

    /**
     * [seconds] of beats from [BED] on, with a pause in the breathing each so many seconds, [every], at each second of it, and none where that is 0.
     * It makes the time between them swing by [depth] ms. The band is some [error] ms off with each beat and misses a share of them, [lost]. Where the
     * heart [races], it beats almost twice as fast.
     */
    private fun beats(
        seconds: Int, error: Double = 0.0, lost: Double = 0.0, seed: Long = 1, depth: Double = 80.0, races: (Double) -> Boolean = { false }, every: (Double) -> Double,
    ): RrIntervals {
        val dice = Dice(seed)
        val at = arrayListOf(0.0)
        var t = 0.0
        var breath = 0.0
        var pause = 0.0
        while (t < seconds) {
            val apart = every(t)
            val interval = (1_000 + 25 * sin(breath) + 40 * sin(2 * PI * t / 900) + if (apart > 0) depth * swing(pause) else 0.0) * if (races(t)) 0.55 else 1.0
            t += interval / 1000
            breath += 2 * PI * 15 / 60 * interval / 1000
            pause = if (apart > 0) (pause + interval / 1000 / apart) % 1.0 else 0.0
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

    private fun stage(from: Int, to: Int, stage: SleepStage) = SleepSegment(BED + from, BED + to, stage)

    /**
     * Three hours: a pause each 45 seconds from the second hour on for 40 minutes, and each 150 in the last 40. Awake at first and twice in between: one
     * stretch is slept through for just half of its time, and another for a little less.
     */
    private val pauses = { t: Double -> if (t in 3_600.0..<6_000.0) 45.0 else if (t >= 8_400) 150.0 else 0.0 }
    private val stages = listOf(
        stage(0, 600, SleepStage.AWAKE), stage(600, 4_500, SleepStage.LIGHT), stage(4_500, 4_617, SleepStage.AWAKE),
        stage(4_617, 6_750, SleepStage.DEEP), stage(6_750, 7_363, SleepStage.AWAKE), stage(7_363, 3 * HOUR - 5, SleepStage.REM),
    )

    /** Which stretch of the night it is that begins at [start], from falling asleep. */
    private fun place(start: Long, asleep: Int = 600) = ((start - BED - asleep) / 300).toInt()

    private fun assertRates(expected: Map<Int, Double>, read: Map<Int, Double?>, what: String) {
        assertEquals(expected.keys, read.keys, what)
        for ((place, rate) in expected) assertEquals(rate, read.getValue(place)!!, 1e-3, "stretch $place $what")
    }

    // --- the sign ---

    @Test
    fun `the sign is where the pauses come one after the other, with the errors of a wrist`() {
        val clean = beats(3 * HOUR, 10.0, 0.02, 3, every = pauses)
        // Every 97 seconds there is a hole of up to 8 in it besides, which a beat on each side of it makes longer.
        val holed = beats(3 * HOUR, 20.0, 0.05, 5, every = pauses).where { it % 97 >= it / 97 % 9 }
        // As the Python version has them.
        val expected = listOf(
            clean to mapOf(
                0 to 0.209308, 1 to 0.057294, 2 to 0.082243, 3 to 0.126247, 4 to 0.066456, 5 to 0.119323, 6 to 0.113484, 7 to 0.086438, 8 to 0.127086,
                9 to 2.673477, 10 to 85.751678, 11 to 87.646135, 12 to 96.804454, 13 to 91.004103, 14 to 87.614533, 15 to 95.101702, 16 to 92.650940,
                17 to 83.815791, 18 to 2.761455, 19 to 0.047741, 20 to 0.058156, 23 to 0.061596, 24 to 0.060257, 25 to 0.073018, 26 to 4.268569, 27 to 7.995280,
                28 to 6.559392, 29 to 10.311419, 30 to 7.708809, 31 to 7.169656, 32 to 9.347632,
            ),
            holed to mapOf(
                0 to 1.833007, 1 to 0.271244, 2 to 1.127529, 3 to 0.895244, 4 to 0.524252, 5 to 0.755119, 6 to 0.822382, 7 to 0.216367, 8 to 0.486501,
                9 to 6.449103, 10 to 82.092976, 11 to 86.643370, 12 to 111.124430, 13 to 108.372620, 14 to 86.770737, 15 to 98.779922, 16 to 87.523464,
                17 to 83.099369, 18 to 8.589979, 19 to 0.321678, 20 to 0.378252, 23 to 0.471971, 24 to 0.612654, 25 to 0.329510, 26 to 3.936565, 27 to 6.650432,
                28 to 7.838815, 29 to 9.182793, 30 to 7.904868, 31 to 10.551495, 32 to 8.422411,
            ),
        )
        for ((rr, rates) in expected) {
            assertRates(rates, NightPauses.read(rr, BED, BED + 3 * HOUR, stages).associate { place(it.start) to it.rate }, "of ${rr.size} beats")
            val night = NightPauses.compute(rr, BED, BED + 3 * HOUR, stages)
            assertEquals(31 to 31, night.stretches.size to night.due)
            assertEquals((10..17).toList(), night.stretches.filter { it.sign }.map { place(it.start) })
            assertTrue(night.stretches.all { it.end - it.start == 300L })
        }
    }

    @Test
    fun `thirty pauses an hour are the least that make a sign`() {
        val rr = beats(HOUR, 10.0, 0.02, 91, depth = 35.0) { 75.0 }
        val rates = listOf(22.797656, 32.444052, 30.410253, 25.735395, 19.004967, 12.905058, 29.440586, 29.924633, 22.269573, 9.296686, 14.701234, 22.162372)
        assertRates(rates.withIndex().associate { it.index to it.value }, NightPauses.read(rr, BED, BED + HOUR, emptyList()).associate { place(it.start, asleep = 0) to it.rate }, "")
        assertEquals(listOf(1, 2), NightPauses.compute(rr, BED, BED + HOUR, emptyList()).stretches.filter { it.sign }.map { place(it.start, asleep = 0) })
    }

    @Test
    fun `a heart that races for a moment counts only so far`() {
        val rr = beats(HOUR, 10.0, 0.02, 91, depth = 35.0, races = { it % 700 < 20 }) { 75.0 }
        val rates = listOf(2.512722, 2.791998, 1.030161, 1.725890, 2.546091, 2.011624, 1.147343, 2.665455, 2.863137, 1.034259, 5.146366, 6.390067)
        assertRates(rates.withIndex().associate { it.index to it.value }, NightPauses.read(rr, BED, BED + HOUR, emptyList()).associate { place(it.start, asleep = 0) to it.rate }, "")
    }

    @Test
    fun `a few minutes are too short to know how much a heart swings`() {
        for ((minutes, rate) in listOf(8 to 82.000668, 9 to 82.080366)) {
            val read = NightPauses.read(beats(minutes * 60, 10.0, 0.02, 2) { 45.0 }, BED, BED + minutes * 60, emptyList())
            assertRates(mapOf(0 to rate), read.associate { place(it.start, asleep = 0) to it.rate }, "of $minutes minutes")
        }
    }

    @Test
    fun `a night without pauses has no sign of them`() {
        for (seed in 1L..4L) {
            val night = NightPauses.compute(beats(8 * HOUR, 20.0, 0.05, seed) { 0.0 }, BED, BED + 8 * HOUR, emptyList())
            assertEquals(96 to 96, night.stretches.size to night.due)
            assertEquals(emptyList(), night.stretches.filter { it.sign }, "with seed $seed")
        }
    }

    // --- which part of the night is read ---

    @Test
    fun `without stages the whole session is read, from its own start`() {
        val night = NightPauses.compute(beats(3 * HOUR, 10.0, 0.02, 3, every = pauses), BED, BED + 3 * HOUR, emptyList())
        assertEquals(36 to 36, night.stretches.size to night.due)
        assertEquals((12..19).toList(), night.stretches.filter { it.sign }.map { place(it.start, asleep = 0) })
    }

    @Test
    fun `pauses while awake, and before and after the sleep, say nothing`() {
        val rr = beats(4 * HOUR, 10.0, 0.02, 7) { t -> if (t < HOUR || t >= 3 * HOUR) 45.0 else 0.0 }
        val slept = listOf(stage(0, HOUR, SleepStage.AWAKE), stage(HOUR, 3 * HOUR, SleepStage.LIGHT), stage(3 * HOUR, 4 * HOUR, SleepStage.OUT_OF_BED))
        val nights = listOf(
            NightPauses.compute(rr, BED, BED + 4 * HOUR, slept),
            NightPauses.compute(rr, BED + HOUR, BED + 3 * HOUR, emptyList()),
            NightPauses.compute(rr, BED + HOUR, BED + 3 * HOUR, listOf(stage(0, 4 * HOUR, SleepStage.LIGHT))),
        )
        for (night in nights) {
            assertEquals(24 to 24, night.stretches.size to night.due)
            assertEquals(BED + HOUR to BED + 3 * HOUR, night.stretches.first().start to night.stretches.last().end)
            assertEquals(emptyList(), night.stretches.filter { it.sign })
        }
    }

    @Test
    fun `only whole stretches are read`() {
        val rr = beats(HOUR) { 0.0 }
        assertEquals(11 to 11, NightPauses.compute(rr, BED, BED + 3_599, emptyList()).let { it.stretches.size to it.due })
        assertEquals(PauseNight(emptyList(), 0), NightPauses.compute(rr, BED, BED + 299, emptyList()))
        assertEquals(PauseNight(emptyList(), 0), NightPauses.compute(rr, BED, BED + HOUR, listOf(stage(0, HOUR, SleepStage.AWAKE))))
    }

    // --- what the band missed ---

    @Test
    fun `a stretch that lacks half of its beats says nothing, and is told apart from one with no sign`() {
        val rr = beats(2 * HOUR, 10.0, 0.02, 2) { 45.0 }
        // Three minutes of the third stretch are missing, two of the sixth, and all of the last hour but its end.
        val holed = NightPauses.compute(rr.where { it !in 600 until 780 && it !in 1_500 until 1_620 && it !in 3_600 until 6_900 }, BED, BED + 2 * HOUR, emptyList())
        assertEquals(24, holed.due)
        assertEquals((0..11).toList() - 2 + 23, holed.stretches.map { place(it.start, asleep = 0) })
        assertEquals(PauseNight(emptyList(), 24), NightPauses.compute(rr, BED + 3 * HOUR, BED + 5 * HOUR, emptyList()))
    }

    @Test
    fun `beats that came out of order are read as if they had not`() {
        val rr = beats(HOUR, 10.0, 0.02, 2) { 45.0 }
        val order = (HOUR / 2 until rr.size) + (0 until HOUR / 2)
        val mixed = RrIntervals(LongArray(rr.size) { rr.timesMs[order[it]] }, IntArray(rr.size) { rr.intervalsMs[order[it]] })
        val night = NightPauses.compute(mixed, BED, BED + HOUR, emptyList())
        assertEquals(NightPauses.compute(rr, BED, BED + HOUR, emptyList()), night)
        assertEquals(12, night.stretches.count { it.sign })
    }

    @Test
    fun `a night needs six clear stretches, and a fifth of its sleep`() {
        assertEquals(MetricQuality.Grade.WEAK, NightPauses.quality(clear = 6, due = 30).grade)
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, NightPauses.quality(clear = 6, due = 31).grade)
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, NightPauses.quality(clear = 5, due = 5).grade)
        assertEquals(MetricQuality.Grade.GOOD to 80, NightPauses.quality(clear = 72, due = 90).let { it.grade to it.coveragePercent })
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, NightPauses.quality(clear = 0, due = 0).grade)
    }

    // --- what a screen says of it ---

    /** A night whose clear stretches are the numbers in [signs], from falling asleep on, each with the sign or without it. */
    private fun night(signs: Map<Int, Boolean>, due: Int = signs.size) =
        PauseNight(signs.map { (place, sign) -> PauseStretch(BED + place * 300L, BED + place * 300L + 300, sign) }, due)

    @Test
    fun `stretches with the sign that touch are one part of the night`() {
        // Nobody knows what happened in the fifth.
        val night = night(mapOf(0 to true, 1 to true, 2 to false, 3 to true, 5 to true, 6 to true, 7 to true))
        assertEquals(listOf(Span(BED, BED + 600), Span(BED + 900, BED + 1_200), Span(BED + 1_500, BED + 2_400)), night.signs)
        assertEquals(emptyList(), night(mapOf(0 to false, 1 to false)).signs)
        assertEquals(emptyList(), PauseNight(emptyList(), 4).signs)
    }

    @Test
    fun `more than a quarter of the clear sleep is more than almost anybody without pauses had`() {
        fun many(signs: Int, clear: Int, due: Int = clear) = night((0 until clear).associateWith { it < signs }, due).many
        assertEquals(listOf(false, true), listOf(many(2, 8), many(3, 8)))
        // Beside what was clear, not all that was slept.
        assertEquals(listOf(false, true), listOf(many(10, 40, due = 60), many(11, 40, due = 60)))
        assertEquals(false, PauseNight(emptyList(), 4).many)
    }

    @Test
    fun `a moment belongs to the clear stretch that it falls in`() {
        val night = night(mapOf(0 to true, 1 to false, 3 to true))
        val found = listOf(-1L, 0L, 299L, 300L, 599L, 600L, 899L, 900L, 1_199L, 1_200L).map { night.at(BED + it)?.let { stretch -> place(stretch.start, asleep = 0) } }
        assertEquals(listOf(null, 0, 0, 1, 1, null, null, 3, 3, null), found)
    }

    private companion object {
        const val BED = 1_795_212_600L
        const val HOUR = 3_600
    }
}
