package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutStory.Effort
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeartAtPaceTest {
    private fun run(day: Int, pace: Int?, bpm: Int?, resting: Int? = 54) = Effort(day * 86_400L, 1, 1_800, 5_000, pace, bpm, null, resting)

    @Test
    fun `runs at other paces are carried to this one along the line from standing`() {
        // Standing is 54 + 26 = 80. A run at 6:00 a km with 150 is 70 above it, which are 84 at 5:00.
        val others = List(4) { run(it, pace = 360, bpm = 150) }
        assertEquals(164, HeartAtPace.of(run(9, pace = 300, bpm = 160), others)?.usual)
        assertEquals(150, HeartAtPace.of(run(9, pace = 360, bpm = 160), others)?.usual)
        assertEquals(140, HeartAtPace.of(run(9, pace = 420, bpm = 160), others)?.usual)
    }

    @Test
    fun `the usual is the middle one, and each run is told from the oldest to this one`() {
        val others = listOf(run(4, 360, 158), run(3, 360, 140), run(2, 360, 151), run(1, 360, 155))
        val found = assertNotNull(HeartAtPace.of(run(9, pace = 360, bpm = 148), others))
        assertEquals(153, found.usual)
        assertEquals(listOf(155, 151, 140, 158, 148), found.each.map { it.bpm })
        assertEquals(listOf(1, 2, 3, 4, 9).map { it * 86_400L }, found.each.map { it.start })
        assertEquals(4, found.others)
        assertEquals(360, found.paceS)
    }

    @Test
    fun `less than six beats from the usual are a matter of the day`() {
        val others = List(4) { run(it, pace = 360, bpm = 150) }
        val found = listOf(144, 145, 150, 155, 156).map { assertNotNull(HeartAtPace.of(run(9, pace = 360, bpm = it), others)) }
        assertEquals(listOf(-6, -5, 0, 5, 6), found.map { it.beats })
        assertEquals(listOf(true, false, false, false, true), found.map { it.differs })
    }

    @Test
    fun `one who gets no fitter has the same number at any pace`() {
        val random = Random(1998)
        repeat(200) {
            val standing = random.nextInt(70, 100)
            val slope = random.nextDouble(18.0, 32.0)
            fun at(day: Int, pace: Int) = run(day, pace, (standing + slope * 1_000 / pace).roundToInt(), resting = standing - 26)
            val mine = at(20, random.nextInt(280, 420))
            val others = List(8) { day -> at(day, (assertNotNull(mine.paceS) * random.nextDouble(0.82, 1.18)).roundToInt()) }
            val usual = assertNotNull(HeartAtPace.of(mine, others)).usual
            assertEquals(assertNotNull(mine.avgHr).toDouble(), usual.toDouble(), 1.0)
        }
    }

    @Test
    fun `a resting heart rate a little off hardly changes it`() {
        val others = List(5) { run(it, pace = 400, bpm = 150) }
        val usual = listOf(44, 54, 64).map { assertNotNull(HeartAtPace.of(run(9, 360, 160, resting = it), others)).usual }
        assertTrue(usual.max() - usual.min() <= 2, "$usual")
    }

    @Test
    fun `what can't be compared tells nothing`() {
        val others = List(4) { run(it, pace = 360, bpm = 150) }
        assertNotNull(HeartAtPace.of(run(9, 360, 150), others))
        assertNull(HeartAtPace.of(run(9, 360, 150, resting = null), others), "nobody knows where the line begins")
        assertNull(HeartAtPace.of(run(9, null, 150), others))
        assertNull(HeartAtPace.of(run(9, 360, null), others))
        assertNull(HeartAtPace.of(run(9, 360, 0), others))
        assertNull(HeartAtPace.of(run(9, 360, 150), others.drop(1)), "three are too few")
        assertNull(HeartAtPace.of(run(9, 360, 80), others), "no higher than standing still")
        // A fifth faster or slower is too far to carry.
        assertNull(HeartAtPace.of(run(9, 290, 150), others))
        assertNull(HeartAtPace.of(run(9, 460, 150), others))
        assertNull(HeartAtPace.of(run(9, 360, 150), others.drop(1) + run(5, 360, null)))
        assertNull(HeartAtPace.of(run(9, 360, 150), others.drop(1) + run(5, 360, 79)))
    }
}
