package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteWayTest {
    private val begin = 1_797_000_000L

    /** Where one is after [metres] to the north, [after] seconds from the start. */
    private fun fix(after: Int, metres: Double) = PhoneFix(begin + after, metres / METRES_A_DEGREE, 0.0, accuracyM = 5f)

    /** A straight way of stretches, each so many seconds long at so many metres a second, with a fix every [every] seconds. */
    private fun going(vararg stretches: Pair<Int, Double>, every: Int = 5): List<PhoneFix> {
        val fixes = mutableListOf(fix(0, 0.0))
        var at = 0
        var metres = 0.0
        for ((seconds, speed) in stretches) {
            var left = seconds
            while (left > 0) {
                val step = minOf(every, left)
                at += step
                left -= step
                metres += step * speed
                fixes += fix(at, metres)
            }
        }
        return fixes
    }

    private fun way(route: List<PhoneFix>, shown: Int? = null, onFoot: Boolean = true): RouteWay {
        val length = route.zipWithNext { a, b -> abs(b.lat - a.lat) * METRES_A_DEGREE }.sum()
        return assertNotNull(RouteWay.of(route, shown ?: length.roundToInt(), route.first().time, route.last().time, onFoot))
    }

    private fun RouteWay.Stretch?.told() = this?.let { "%.0f s from %.0f m".format(java.util.Locale.ROOT, to - from, start) }

    @Test
    fun `at an even pace every kilometre takes as long`() {
        val way = way(going(1_500 to 4.0))
        assertEquals(listOf(250, 250, 250, 250, 250, 250), way.kilometres().map { it.seconds })
        assertEquals("250 s from 0 m", way.fastest(1_000.0).told())
        assertEquals("1500 s from 0 m", way.fastest(6_000.0).told())
        assertNull(way.fastest(6_100.0), "it never went that far")
    }

    @Test
    fun `the fastest kilometre begins anywhere, also between two fixes`() {
        // 3 100 m at 3 m/s, 1 000 m at 5 m/s and the rest at 3 m/s: no split has the whole of the fast part.
        val way = way(going(1_033 to 3.001, 200 to 5.0, 700 to 3.0, every = 7))
        assertEquals("200 s from 3100 m", way.fastest(1_000.0).told())
        assertTrue(way.kilometres().filter { it.metres > 999 }.all { it.seconds > 200 }, "${way.kilometres()}")
        // Half of it slow: 500 m at 5 m/s are in any window of 2 km that has them all.
        assertEquals("533 s from 2100 m", way.fastest(2_000.0).told())
    }

    @Test
    fun `a stop in the middle counts, and one at either end doesn't`() {
        val stop = going(125 to 4.0) + listOf(fix(185, 500.0)) + going(125 to 4.0).drop(1).map { it.copy(time = it.time + 185, lat = it.lat + 500 / METRES_A_DEGREE) }
        assertEquals("310 s from 0 m", way(stop).fastest(1_000.0).told())
        assertEquals("125 s from 0 m", way(stop).fastest(500.0).told())
        val late = listOf(fix(0, 0.0), fix(90, 0.0)) + going(250 to 4.0).drop(1).map { it.copy(time = it.time + 90) }
        assertEquals("250 s from 0 m", way(late).fastest(1_000.0).told())
    }

    @Test
    fun `the rest before a fast kilometre is no part of it`() {
        // Three times 1 km, the second one faster, with two minutes of rest between them. The phone keeps no place while one stands still.
        val fixes = mutableListOf<PhoneFix>()
        var at = 0
        for ((i, seconds) in listOf(320, 250, 320).withIndex()) {
            val leg = going(seconds to 1_000.0 / seconds, every = 2)
            fixes += (if (i == 0) leg else leg.drop(1)).map { it.copy(time = it.time + at, lat = it.lat + 1_000 * i / METRES_A_DEGREE) }
            at = (fixes.last().time - begin).toInt() + 120
        }
        assertEquals("250 s from 1000 m", way(fixes).fastest(1_000.0).told())
        assertEquals(320 + 120 + 250 + 120 + 320, way(fixes).fastest(3_000.0)?.seconds, "it is within 3 km")
    }

    @Test
    fun `no other window is faster, and none of the splits is`() {
        val random = Random(1978)
        repeat(200) { run ->
            val every = random.nextInt(5, 20)
            // In every other one it stops now and then. Otherwise from one fix to the next it goes far enough to be sure that it went.
            val stops = run % 2 == 1
            val route = going(
                *Array(random.nextInt(3, 40)) { random.nextInt(1, 20) * every to if (stops && random.nextInt(8) == 0) 0.0 else random.nextDouble(3.01, 6.0) }, every = every,
            )
            val way = way(route)
            val best = way.fastest(1_000.0)
            for (split in way.kilometres().filter { it.metres > 999 }) assertTrue(assertNotNull(best).seconds <= split.seconds, "run $run: $best, $split")
            // When it went on after a stop isn't known to the second.
            if (stops) return@repeat
            val times = route.map { (it.time - begin).toDouble() }
            val metres = route.map { it.lat * METRES_A_DEGREE }.let { raw -> raw.map { it * way.metres / raw.last() } }
            // When it was at so many metres: the first moment for an end, the last for a beginning.
            fun moment(goal: Double, first: Boolean): Double {
                val i = if (first) metres.indexOfFirst { it >= goal } else metres.indexOfLast { it <= goal }
                return when {
                    first && i > 0 -> times[i - 1] + (goal - metres[i - 1]) / (metres[i] - metres[i - 1]) * (times[i] - times[i - 1])
                    !first && i < metres.lastIndex && metres[i] < goal -> times[i] + (goal - metres[i]) / (metres[i + 1] - metres[i]) * (times[i + 1] - times[i])
                    else -> times[i]
                }
            }
            for (goal in listOf(100.0, 400.0, 1_000.0)) {
                val found = way.fastest(goal)
                if (metres.last() < goal - 0.5) assertNull(found, "run $run")
                if (metres.last() < goal + 0.5) continue
                val all = (0..400).map { it / 400.0 * (metres.last() - goal) }.minOf { moment(it + goal, first = true) - moment(it, first = false) }
                assertNotNull(found, "run $run")
                assertTrue(found.to - found.from <= all + 0.05, "run $run, $goal m: $found, but $all s")
                val again = moment(found.start + goal, first = true) - moment(found.start, first = false)
                assertEquals(again, found.to - found.from, 0.1, "run $run, $goal m: it did take that long there")
            }
        }
    }

    @Test
    fun `the way adds up to the distance that the app tells`() {
        // Fixes a little off make a route longer than the way was: 5 200 m where the workout had 5 000.
        val way = way(going(1_300 to 4.0), shown = 5_000)
        assertTrue(way.sure)
        assertEquals(5_000.0, way.metres, 0.5)
        assertEquals(listOf(1_000, 1_000, 1_000, 1_000, 1_000), way.kilometres().map { Math.round(it.metres).toInt() })
        assertEquals(260, way.fastest(1_000.0)?.seconds)
        // Corners cut short: 4 900 m of 5 000.
        assertEquals(5_000.0, way(going(1_225 to 4.0), shown = 5_000).metres, 0.5)
        // Without the beginning, what is missing isn't spread over the rest.
        val route = going(1_225 to 4.0)
        assertEquals(4_900.0, assertNotNull(RouteWay.of(route, 5_000, begin - 60, route.last().time, onFoot = true)).metres, 0.5)
        // Standing at the end is no part missing: the fixes go on.
        assertEquals(5_000.0, way(going(1_225 to 4.0, 120 to 0.0), shown = 5_000).metres, 0.5)
        // The phone keeps only the steps of its own routes, so the metres after the last one are missing, however long it stood there.
        val steps = going(1_249 to 4.0)
        assertEquals(5_003.0, assertNotNull(RouteWay.of(steps, 5_003, begin, steps.last().time + 90, onFoot = true)).metres, 0.5)
    }

    @Test
    fun `what the route lacks of the distance has to fit into the time that it lacks`() {
        val route = going(1_000 to 4.0)
        // 4 km of the 5, with a place every five seconds from the beginning to the end: one of the two is wrong, and nobody knows which.
        assertFalse(way(route, shown = 5_000).sure)
        // Without the first four minutes, what is there took as long as it says.
        val late = assertNotNull(RouteWay.of(route, 5_000, begin - 250, route.last().time, onFoot = true))
        assertTrue(late.sure)
        assertEquals(4_000.0, late.metres, 0.5)
        val early = assertNotNull(RouteWay.of(route, 5_000, begin, route.last().time + 250, onFoot = true))
        assertTrue(early.sure)
        // A minute with no fixes in the middle: some 500 m could have been gone in it, but not 5 km.
        val hole = route.filter { it.time - begin !in 400..460 }
        assertEquals(listOf(true, false), listOf(5_000, 10_000).map { way(hole, shown = it).sure })
    }

    @Test
    fun `the fastest of the part that is known isn't told when the workout was faster than that`() {
        // 10 km in 50 minutes, and the route has 30 of them: 5 km in which each took 6 minutes. The other half took 4 each.
        fun part(speed: Double, seconds: Int) = assertNotNull(RouteWay.of(going(seconds to speed), 10_000, begin, begin + 3_000, onFoot = true))
        val slow = part(5_000 / 1_800.0, 1_800)
        assertTrue(slow.sure)
        assertEquals(listOf(null, null), listOf(1_000.0, 5_000.0).map { slow.fastest(it) })
        val fast = part(5_000 / 1_200.0, 1_200)
        assertEquals(listOf(240, 1_200), listOf(1_000.0, 5_000.0).map { fast.fastest(it)?.seconds })
        // At the pace of the whole workout it can be the fastest, give or take what a route is off by.
        assertEquals(330, part(1_000 / 330.0, 1_800).fastest(1_000.0)?.seconds)
        // A long stop is part of what the workout took.
        assertEquals(1_250 + 900, way(going(500 to 4.0, 900 to 0.0, 750 to 4.0)).fastest(5_000.0)?.seconds)
    }

    @Test
    fun `a route much longer than the workout tells no time`() {
        val way = way(going(1_500 to 4.0), shown = 5_000)
        assertFalse(way.sure)
        assertEquals(6, way.kilometres().size, "its splits are still what it has")
        assertFalse(assertNotNull(RouteWay.of(going(1_500 to 4.0), null, begin, begin + 1_500, onFoot = true)).sure, "and with no distance there is nothing to hold it against")
    }

    @Test
    fun `a fix far off is left out, and a new place begins anew`() {
        val route = going(500 to 4.0)
        val spike = route.toMutableList().apply { this[50] = fix(250, 1_800.0) }
        assertEquals(2_000.0, way(spike, shown = 2_000).metres, 0.5)
        assertEquals(250, way(spike, shown = 2_000).fastest(1_000.0)?.seconds)
        // From one second to the next it is 700 m away, and stays there.
        val jump = route.map { if (it.time - begin <= 250) it else it.copy(lat = it.lat + 700 / METRES_A_DEGREE) }
        val way = way(jump, shown = 2_000)
        assertTrue(way.metres < 2_001, "the 700 m were never gone: ${way.metres}")
        assertTrue(assertNotNull(way.fastest(1_000.0)).seconds in 250..256, "${way.fastest(1_000.0)}")
    }

    @Test
    fun `what was gone with no fixes is no faster than the rest`() {
        // 1 km at 3 m/s, then nothing for a minute, and then 600 m further: 10 m/s in a tunnel.
        val route = going(330 to 3.0) + listOf(fix(390, 1_590.0)) + (1..66).map { fix(390 + 5 * it, 1_590.0 + 15 * it) }
        val way = way(route, shown = 2_160)
        assertTrue(way.metres < 2_400, "${way.metres}")
        assertTrue(assertNotNull(way.fastest(1_000.0)).seconds > 320, "${way.fastest(1_000.0)}")
        // Standing still for a while is no hole.
        val stop = going(200 to 3.0) + listOf(fix(320, 605.0)) + (1..40).map { fix(320 + 5 * it, 605.0 + 15 * it) }
        assertEquals(1_205.0, way(stop).metres, 1.0)
    }

    @Test
    fun `fixes that wander make the way no longer`() {
        val random = Random(1986)
        // How far off a fix is changes little from one second to the next, and stays within some metres.
        var north = 0.0
        var east = 0.0
        fun wander(before: Double) = 0.95 * before + random.nextDouble(-1.2, 1.2)
        // A walk with a fix every second and five minutes on a bench in the middle.
        val bench = going(700 to 1.4, 300 to 0.0, 700 to 1.4, every = 1).map {
            north = wander(north)
            east = wander(east)
            it.copy(lat = it.lat + north / METRES_A_DEGREE, lon = it.lon + east / METRES_A_DEGREE)
        }
        val raw = bench.zipWithNext { a, b -> RoutePrivacy.distanceMeters(a.lat, a.lon, b.lat, b.lon) }.sum()
        assertTrue(raw > 2_300, "added up one by one they make $raw m")
        val way = way(bench, shown = 1_960)
        assertTrue(way.sure)
        assertEquals(1_960.0, way.metres, 60.0)
        assertEquals(714.0, assertNotNull(way.fastest(1_000.0)).let { it.to - it.from } - 300, 40.0)
    }

    @Test
    fun `a stretch tells how far down it went`() {
        fun down(perKm: Double) = going(1_000 to 4.0).map { it.copy(altitudeM = 500 - (it.time - begin) * 4 * perKm / 1_000) }
        val way = way(down(30.0))
        // A metre less, because where the route begins there are only heights to one side.
        assertEquals(29, way.drop(assertNotNull(way.fastest(1_000.0))))
        assertEquals(-29, way(down(-30.0)).let { it.drop(assertNotNull(it.fastest(1_000.0))) })
        val unknown = way(going(1_000 to 4.0))
        assertNull(unknown.drop(assertNotNull(unknown.fastest(1_000.0))))
    }

    @Test
    fun `it tells how far along it was at any moment, and whether that was seen`() {
        // 100 s at 4 m/s, two minutes with no fix in which 360 m were gone, and 100 s more.
        val route = going(100 to 4.0, 120 to 3.0, 100 to 4.0).filter { it.time <= begin + 100 || it.time >= begin + 220 }
        val way = way(route)
        assertEquals(begin.toDouble() to begin + 320.0, way.from to way.to)
        fun gone(after: Double) = way.gone(begin + after).roundToInt()
        assertEquals(listOf(0, 0, 10, 400, 580, 760, 1_160, 1_160), listOf(-5.0, 0.0, 2.5, 100.0, 160.0, 220.0, 320.0, 400.0).map(::gone))
        fun seen(from: Int, to: Int) = way.seen(begin + from.toDouble(), begin + to.toDouble())
        assertTrue(seen(0, 100) && seen(220, 320))
        assertFalse(seen(90, 101) || seen(130, 150) || seen(0, 320) || seen(219, 280))
        assertFalse(seen(-60, 20) || seen(300, 360), "nothing is known of what was outside it")
    }

    @Test
    fun `with less than two fixes there is no way`() {
        assertNull(RouteWay.of(emptyList(), 1_000, begin, begin + 60, onFoot = true))
        assertNull(RouteWay.of(listOf(fix(0, 0.0)), 1_000, begin, begin + 60, onFoot = true))
        assertNull(RouteWay.of(listOf(fix(0, 0.0), fix(0, 10.0)), 1_000, begin, begin + 60, onFoot = true), "two at the same second")
    }

    private companion object {
        const val METRES_A_DEGREE = 6_371_000 * Math.PI / 180
    }
}
