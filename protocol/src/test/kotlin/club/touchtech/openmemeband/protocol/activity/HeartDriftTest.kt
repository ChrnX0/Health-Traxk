package club.touchtech.openmemeband.protocol.activity

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HeartDriftTest {
    private val begin = 1_797_000_000L

    /**
     * A run to the north of so many seconds at so many metres a second each, with a place every five seconds, but for the ones that got [lost], and
     * [height] at each metre.
     */
    private fun way(vararg legs: Pair<Int, Double>, shown: Double = 1.0, lost: IntRange = IntRange.EMPTY, height: ((Double) -> Double)? = null): RouteWay {
        var metres = 0.0
        var at = begin
        fun place() = PhoneFix(at, metres / METRES_A_DEGREE, 0.0, altitudeM = height?.invoke(metres), accuracyM = 5f)
        val places = mutableListOf(place())
        for ((seconds, speed) in legs) repeat(seconds / 5) {
            at += 5
            metres += 5 * speed
            places += place()
        }
        return assertNotNull(RouteWay.of(places.filter { it.time - begin !in lost }, (metres * shown).roundToInt(), begin, at, onFoot = true))
    }

    /** A reading a second, for so many [minutes]: [bpm] says what it is so many seconds in. */
    private fun heart(minutes: Int, bpm: (Int) -> Int) = (0..minutes * 60).map { begin + it to bpm(it) }

    private fun of(way: RouteWay, heart: List<Pair<Long, Int>>, resting: Int? = 54) = HeartDrift.of(way, heart, holdSeconds = 30, resting = resting)

    @Test
    fun `the heart rate rises and the pace doesn't`() {
        // Ten minutes to warm up, and from there on two halves of 20.
        val drift = assertNotNull(of(way(3_000 to 3.0), heart(50) { if (it < 600) 100 + it / 12 else if (it < 1_800) 150 else 157 }))
        assertEquals(HeartDrift.Half(begin + 600, begin + 1_800, paceS = 333, bpm = 150), drift.first)
        assertEquals(HeartDrift.Half(begin + 1_800, begin + 3_000, paceS = 333, bpm = 157), drift.second)
        assertEquals(7, drift.beats)
        assertEquals(HeartDrift.Kind.RISES, drift.kind)
    }

    @Test
    fun `the second half is held against its own pace`() {
        // Standing is 80. A tenth slower asks for 63 beats more than that, not for 70: 143.
        val slower = assertNotNull(of(way(1_800 to 3.0, 1_200 to 2.7), heart(50) { 150 }))
        assertEquals(7 to HeartDrift.Kind.RISES, slower.beats to slower.kind)
        // Faster, and with the beats that this asks for: 308 seconds a kilometre and not 333.
        val faster = assertNotNull(of(way(1_800 to 3.0, 1_200 to 3.25), heart(50) { if (it < 1_800) 150 else 156 }))
        assertEquals(0 to HeartDrift.Kind.KEEPS, faster.beats to faster.kind)
        val calmer = assertNotNull(of(way(1_800 to 3.0, 1_200 to 3.25), heart(50) { 150 }))
        assertEquals(-6 to HeartDrift.Kind.FALLS, calmer.beats to calmer.kind)
    }

    @Test
    fun `a few beats are none`() {
        fun kind(second: Int) = assertNotNull(of(way(3_000 to 3.0), heart(50) { if (it < 1_800) 150 else second })).kind
        // The heart rate for the pace went up by 2.5%: 3.75 of 150.
        assertEquals(HeartDrift.Kind.KEEPS, kind(153))
        assertEquals(HeartDrift.Kind.RISES, kind(154))
        assertEquals(HeartDrift.Kind.KEEPS, kind(147))
        assertEquals(HeartDrift.Kind.FALLS, kind(146))
    }

    @Test
    fun `a stop and the minute after it are left out`() {
        // Every ten minutes of the second half it stands still for one, and the heart rate comes down by 40 and goes up again within the next.
        val legs = arrayOf(1_800 to 3.0) + List(2) { listOf(60 to 0.0, 540 to 3.0) }.flatten()
        val heart = heart(50) { s ->
            val since = (s - 1_800).takeIf { it >= 0 }?.rem(600)
            150 - if (since == null || since >= 120) 0 else if (since < 60) since * 40 / 60 else (120 - since) * 40 / 60
        }
        val drift = assertNotNull(of(way(*legs), heart))
        assertEquals(Triple(150, 150, 0), Triple(drift.first.bpm, drift.second.bpm, drift.beats))
        assertEquals(drift.first.paceS, drift.second.paceS)
    }

    @Test
    fun `minutes in which the phone lost its way are left out`() {
        // For ten minutes there is no place, and the straight line over them is a fifth shorter than what was run. Slower with as many beats would be a rise.
        val drift = assertNotNull(of(way(1_800 to 3.0, 600 to 2.4, 600 to 3.0, lost = 1_801..2_399), heart(50) { 150 }))
        assertEquals(Triple(333, 333, 0), Triple(drift.first.paceS, drift.second.paceS, drift.beats))
        assertNull(of(way(1_800 to 3.0, 660 to 2.4, 540 to 3.0, lost = 1_801..2_459), heart(50) { 150 }), "too few are left")
    }

    @Test
    fun `what isn't one even run tells nothing`() {
        val steady = heart(50) { 150 }
        assertNotNull(of(way(3_000 to 3.0), steady))
        // Two minutes fast and two slow, over and over.
        assertNull(of(way(*Array(25) { if (it % 2 == 0) 120 to 4.5 else 120 to 2.0 }), steady))
        // The second half much slower than the first: the line doesn't reach that far.
        assertNull(of(way(1_800 to 3.4, 1_200 to 2.6), steady))
        assertNotNull(of(way(2_400 to 3.0), steady), "40 minutes are enough")
        assertNull(of(way(2_340 to 3.0), steady), "39 are not")
        assertNull(of(way(3_000 to 3.0), steady, resting = null))
        assertNull(of(way(3_000 to 3.0), heart(50) { 80 }), "no higher than standing still")
        assertNull(of(way(3_000 to 3.0, shown = 0.7), steady), "the route is of another length")
    }

    @Test
    fun `half of the minutes have to be read, in each half`() {
        fun read(share: Int) = heart(50) { 150 }.filter { (at, _) -> at < begin + 1_800 || (at - begin) / 60 % 10 < share }
        assertNotNull(of(way(3_000 to 3.0), read(6)))
        assertNull(of(way(3_000 to 3.0), read(4)))
        // One reading a minute, which is what there is of a workout with no seconds of its own.
        val spots = heart(50) { if (it < 1_800) 150 else 157 }.filter { (at, _) -> (at - begin) % 60 == 20L }
        assertEquals(7, assertNotNull(HeartDrift.of(way(3_000 to 3.0), spots, holdSeconds = 90, resting = 54)).beats)
    }

    @Test
    fun `the way up in only one half is no drift`() {
        val heart = heart(50) { if (it < 1_800) 150 else 157 }
        // 5 400 m until the second half, and from there on one metre up in each hundred.
        assertNull(of(way(3_000 to 3.0, height = { maxOf(0.0, it - 5_400) / 100 }), heart))
        assertNull(of(way(3_000 to 3.0, height = { 100 - maxOf(0.0, it - 5_400) / 100 }), heart), "nor the way down")
        assertEquals(7, of(way(3_000 to 3.0, height = { it / 100 }), heart)?.beats, "up all along")
        assertEquals(7, of(way(3_000 to 3.0, height = { maxOf(0.0, it - 5_400) / 400 }), heart)?.beats, "hardly")
    }

    private companion object {
        const val METRES_A_DEGREE = 6_371_000 * PI / 180
    }
}
