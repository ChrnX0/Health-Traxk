package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.hometest.MadeWalk.Companion.fix
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk.Cue
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalkRunTest {
    /** Every second from [from] on: a place, a word of the band, and then what [each] does. */
    private fun WalkRun.pass(from: Int, to: Int, speed: Double = 1.5, accuracyM: Double = 4.0, bpm: (Int) -> Int = { 100 }, each: (Int) -> Unit = {}) {
        for (s in from..to) {
            gone += speed
            place(fix(s * 1000L, gone, speed = speed, accuracyM = accuracyM))
            told(s * 1000L, RealtimeStats(steps = 3000 + (gone / 0.75).toInt(), null, bpm(s), null))
            each(s)
        }
    }

    private var gone = 0.0

    @Test
    fun `it may begin once the phone has known its place well for five seconds`() {
        val run = WalkRun()
        assertEquals(Stage.LOOKING, run.at(0).stage)
        assertFalse(run.at(0).mayBegin)
        assertNull(run.at(0).accuracyM)
        run.pass(1, 10, speed = 0.0, accuracyM = 40.0)
        assertEquals(40.0, run.at(10_000).accuracyM)
        assertFalse(run.at(10_000).mayBegin)
        run.pass(11, 14, speed = 0.0, accuracyM = 9.0)
        assertFalse(run.at(14_000).mayBegin)
        run.pass(15, 16, speed = 0.0, accuracyM = 9.0)
        assertTrue(run.at(16_000).mayBegin)
        // Lost again.
        assertFalse(run.at(25_000).mayBegin)
        assertNull(run.at(25_000).accuracyM)
    }

    @Test
    fun `a place once known well isn't lost to a second that is a little less sure`() {
        val run = WalkRun()
        run.pass(1, 6, speed = 0.0, accuracyM = 14.0)
        assertTrue(run.at(6_000).mayBegin)
        run.pass(7, 20, speed = 0.0, accuracyM = 25.0) { assertTrue(run.at(it * 1000L).mayBegin, "$it") }
        // Much less sure, it has to be found anew, and as well as at first.
        run.pass(21, 21, speed = 0.0, accuracyM = 26.0)
        assertFalse(run.at(21_000).mayBegin)
        run.pass(22, 40, speed = 0.0, accuracyM = 16.0) { assertFalse(run.at(it * 1000L).mayBegin, "$it") }
        run.pass(41, 45, speed = 0.0, accuracyM = 15.0)
        assertTrue(run.at(45_000).mayBegin)
    }

    @Test
    fun `after seconds without any place it has to be known well anew`() {
        val run = WalkRun()
        run.pass(1, 6, speed = 0.0, accuracyM = 5.0)
        run.pass(12, 30, speed = 0.0, accuracyM = 20.0) { assertFalse(run.at(it * 1000L).mayBegin, "$it") }
    }

    @Test
    fun `another way to measure can be chosen until it begins, and the pulse of before stays known`() {
        val run = WalkRun()
        run.pass(1, 10, speed = 0.0, accuracyM = 60.0, bpm = { 70 })
        assertFalse(run.at(10_000).mayBegin)
        run.measure(30.0)
        assertEquals(30.0, run.lengthM)
        assertTrue(run.begin(10_000))
        run.measure(null)
        assertEquals(30.0, run.lengthM)
        assertTrue(run.turn(50_000))
        val result = assertNotNull(run.result(380_000))
        assertEquals(70, result.body.before)
        assertEquals(1, result.lengths)
    }

    @Test
    fun `the walk goes from the countdown to the pulse a minute after`() {
        val run = WalkRun()
        run.pass(1, 10, speed = 0.0)
        assertTrue(run.begin(10_000))
        assertFalse(run.begin(10_500))
        assertEquals(Stage.COUNTDOWN, run.at(10_000).stage)
        assertEquals(10_000, run.at(10_000).leftMs)
        assertNull(run.result(19_000))
        run.pass(11, 20, speed = 0.0)
        assertEquals(Stage.WALKING, run.at(20_000).stage)
        assertEquals(360_000, run.at(20_000).leftMs)
        run.pass(21, 379)
        assertEquals(Stage.WALKING, run.at(379_000).stage)
        assertEquals(1_000, run.at(379_000).leftMs)
        assertEquals(538.0, assertNotNull(run.at(379_000).metres), 2.0)
        run.pass(380, 385)
        assertEquals(Stage.RECOVERY, run.at(385_000).stage)
        val result = assertNotNull(run.result(385_000))
        assertEquals(539.0, assertNotNull(result.walked).metres, 1.5)
        assertNull(result.body.drop)
        run.pass(386, 460, speed = 0.0, bpm = { if (it < 420) 90 else 70 })
        assertEquals(Stage.OVER, run.at(460_000).stage)
        assertEquals(30, assertNotNull(run.result(460_000)).body.drop?.bpm)
        assertEquals(result.walked, run.result(460_000)?.walked)
    }

    @Test
    fun `nobody has to wait for the pulse`() {
        val run = WalkRun()
        run.pass(1, 10)
        run.begin(10_000)
        run.pass(11, 390)
        run.skip(390_000)
        assertEquals(Stage.OVER, run.at(390_000).stage)
        // Before the end of the walk there is nothing to skip.
        val other = WalkRun()
        other.pass(1, 10)
        other.begin(10_000)
        other.skip(11_000)
        other.skip(300_000)
        assertEquals(Stage.WALKING, other.at(300_000).stage)
        assertEquals(Stage.RECOVERY, other.at(381_000).stage)
    }

    @Test
    fun `without a place it doesn't begin, unless the course was measured`() {
        assertFalse(WalkRun().begin(5_000))
        val run = WalkRun(lengthM = 30.0)
        assertTrue(run.at(0).mayBegin)
        assertTrue(run.begin(5_000))
        assertFalse(run.turn(10_000))
        for (s in 35..375 step 20) assertTrue(run.turn(s * 1000L), "$s")
        assertEquals(18, run.at(374_000).lengths)
        assertFalse(run.turn(376_000))
        val result = assertNotNull(run.result(380_000))
        assertEquals(18, result.lengths)
        assertEquals(540.0, assertNotNull(result.walked).metres, 0.1)
        assertEquals(Grade.GOOD, result.walked?.quality?.grade)
        assertNull(result.walked?.stops)
    }

    @Test
    fun `a tap taken back is gone`() {
        val run = WalkRun(lengthM = 30.0)
        run.begin(0)
        run.turn(30_000)
        run.turn(50_000)
        run.takeBack()
        assertEquals(1, run.at(51_000).lengths)
    }

    @Test
    fun `a tap taken back takes its metres along`() {
        val run = WalkRun(lengthM = 30.0)
        run.begin(0)
        assertTrue(run.turn(30_000))
        assertTrue(run.turn(37_000))
        assertEquals(60.0, assertNotNull(run.at(37_000).metres), 0.1)
        run.takeBack()
        assertEquals(42.0, assertNotNull(run.at(38_000).metres), 0.1, "eight seconds into the second length, at the pace of the first")
    }

    @Test
    fun `an end nobody tapped can still be put in after the walk`() {
        val run = WalkRun(lengthM = 30.0)
        run.begin(5_000)
        for (s in 35..375 step 20) if (s != 115) assertTrue(run.turn(s * 1000L), "$s")
        assertEquals(5, run.doubtful)
        run.putIn()
        val result = assertNotNull(run.result(380_000))
        assertNull(run.doubtful)
        assertEquals(18, result.lengths)
        assertEquals(540.0, assertNotNull(result.walked).metres, 0.1)
        assertEquals(Grade.GOOD, result.walked?.quality?.grade)
    }

    @Test
    fun `the phrases are said by the walk's own clock`() {
        val run = WalkRun()
        run.pass(1, 10)
        run.begin(10_000)
        val said = mutableListOf<Pair<Cue, Int>>()
        run.pass(11, 200, speed = 0.0) { s -> run.cue(s * 1000L)?.let { said += it to s } }
        assertEquals(listOf(Cue.GO_ON to 50, Cue.FIVE_LEFT to 80, Cue.GO_ON to 90, Cue.GO_ON to 120, Cue.FOUR_LEFT to 140, Cue.GO_ON to 150, Cue.GO_ON to 180, Cue.HALFWAY to 200), said)
        assertTrue(run.at(200_000).resting)
    }

    @Test
    fun `who walks isn't asked to go on`() {
        val run = WalkRun()
        run.pass(1, 10)
        run.begin(10_000)
        val said = mutableListOf<Cue>()
        run.pass(11, 385) { s -> run.cue(s * 1000L)?.let { said += it } }
        assertEquals(listOf(Cue.FIVE_LEFT, Cue.FOUR_LEFT, Cue.HALFWAY, Cue.TWO_LEFT, Cue.ONE_LEFT, Cue.STOP), said)
        assertFalse(run.at(300_000).resting)
    }

    @Test
    fun `the metres on the screen never get fewer`() {
        val run = WalkRun()
        val walk = MadeWalk(7, MadeWalk.Way.STRAIGHT, MadeWalk.Signal.UNDER_TREES, stops = 2)
        var shown = 0.0
        walk.fixes.forEach { fix ->
            run.place(fix)
            if (fix.ms >= MadeWalk.START - 10_000 + 8_000 && run.at(fix.ms).stage == Stage.LOOKING) run.begin(fix.ms)
            val metres = run.at(fix.ms).metres ?: return@forEach
            assertTrue(metres >= shown, "$metres after $shown")
            shown = metres
        }
        assertTrue(shown > 300, "$shown")
    }

    @Test
    fun `a phone that never tells its place has nothing to tell at the end`() {
        val run = WalkRun()
        run.pass(1, 10)
        run.begin(10_000)
        assertEquals(Stage.WALKING, run.at(200_000).stage)
        assertNull(run.at(200_000).metres)
        assertNull(assertNotNull(run.result(400_000)).walked)
    }
}
