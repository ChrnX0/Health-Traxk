package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.hometest.MadeWalk.Companion.START
import club.touchtech.openmemeband.protocol.hometest.MadeWalk.Companion.fix
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalkMeterTest {
    private fun meter(fixes: List<WalkFix>) = WalkMeter().apply { fixes.forEach(::add) }

    private fun WalkMeter.whole() = assertNotNull(walked(START, START + 360_000))

    /** One fix a second from five seconds before the start to three after the end, [late] milliseconds after the full second, at a pace that depends on the second. */
    private fun walk(late: Long = 0, told: (Double) -> Double? = { it }, accuracyM: Double? = 4.0, altitudeM: (Double) -> Double? = { null }, pace: (Double) -> Double): List<WalkFix> {
        var metres = 0.0
        return (-5..363).map { second ->
            val t = second + late / 1000.0
            if (second > -5) metres += (0 until 100).sumOf { pace(t - 1 + (it + 0.5) / 100) } / 100
            fix(START + second * 1000 + late, metres, speed = told(pace(t)), accuracyM = accuracyM, altitudeM = altitudeM(t))
        }
    }

    private fun WalkFix.at(speed: Double) = copy(place = place.copy(speedMs = speed.toFloat()))

    private fun assertNear(expected: Double, slack: Double, actual: Double) = assertTrue(abs(actual - expected) <= slack, "expected $expected ± $slack, was $actual")

    @Test
    fun `a steady walk is as long as its pace times six minutes`() {
        val walked = meter(walk { 1.5 }).whole()
        assertNear(540.0, 0.1, walked.metres)
        assertEquals(listOf(90, 90, 90, 90, 90, 90), walked.minutes.map { Math.round(it).toInt() })
        assertEquals(0, walked.stops)
        assertEquals(Grade.GOOD, walked.quality.grade)
    }

    @Test
    fun `it is cut at the very moment of the start and of the end, whenever the phone told its place`() = listOf(0L, 1L, 400L, 999L).forEach { late ->
        assertNear(1.5 * 360, 0.1, meter(walk(late) { 1.5 }).whole().metres)
        // Two seconds and a half of it.
        assertNear(3.75, 0.01, assertNotNull(meter(walk(late) { 1.5 }).walked(START + 100_250, START + 102_750)).metres)
    }

    @Test
    fun `only what is walked between start and end counts`() {
        // Someone who strolls about before the start and doesn't stop at once at the end.
        val walked = meter(walk { if (it < 0) 0.8 else if (it < 360) 1.6 else 1.0 }).whole()
        assertNear(576.0, 1.5, walked.metres)
    }

    @Test
    fun `the minutes add up to the whole, and tell where one got slower`() {
        val walked = meter(walk(300) { 1.8 - it.coerceIn(0.0, 360.0) / 600 }).whole()
        assertNear(walked.metres, 0.01, walked.minutes.sum())
        assertEquals(walked.minutes.sortedDescending(), walked.minutes)
        assertEquals(6, walked.minutes.size)
        assertEquals(2, assertNotNull(meter(walk { 1.5 }).walked(START, START + 61_000)).minutes.size)
    }

    @Test
    fun `a rest on the way is told with its seconds`() {
        val walked = meter(walk { if (it in 100.0..125.0 || it in 200.0..212.0) 0.0 else 1.4 }).whole()
        assertEquals(2, walked.stops)
        assertNear(37.0, 3.0, assertNotNull(walked.stoppedS).toDouble())
        assertNear(1.4 * 323, 3.0, walked.metres)
    }

    @Test
    fun `a moment's halt, such as to let somebody pass, is no rest`() {
        assertEquals(0, meter(walk { if (it in 100.0..103.0) 0.0 else 1.4 }).whole().stops)
    }

    @Test
    fun `a rest is one, even if the phone tells a few quick seconds in the middle of it`() {
        val fixes = walk { if (it in 100.0..120.0) 0.0 else 1.4 }.map { if (it.ms in START + 108_000..START + 110_000) it.at(0.7) else it }
        val walked = meter(fixes).whole()
        assertEquals(1, walked.stops)
        assertNear(20.0, 1.0, assertNotNull(walked.stoppedS).toDouble())
        // Nor does it end where the phone loses its place for a while.
        val lost = meter(walk { if (it in 100.0..130.0) 0.0 else 1.4 }.filter { it.ms !in START + 108_000..START + 120_000 }).whole()
        assertEquals(1, lost.stops)
        assertEquals(30, lost.stoppedS)
        // Whoever goes on for ten seconds and rests again rested twice.
        assertEquals(2, meter(walk { if (it in 100.0..110.0 || it in 120.0..130.0) 0.0 else 1.4 }).whole().stops)
    }

    @Test
    fun `a rest at the very end counts as one`() {
        val walked = meter(walk { if (it > 330) 0.0 else 1.4 }).whole()
        assertEquals(1, walked.stops)
        assertNear(30.0, 2.0, assertNotNull(walked.stoppedS).toDouble())
    }

    @Test
    fun `standing still adds nothing however much the place wanders`() {
        val fixes = (-5..363).map { fix(START + it * 1000L, 8 * cos(it / 40.0), 8 * sin(it / 40.0), speed = 0.2) }
        val walked = meter(fixes).whole()
        assertEquals(0.0, walked.metres)
        assertEquals(1, walked.stops)
        assertEquals(360, walked.stoppedS)
    }

    @Test
    fun `where the phone lost its place the walk went on at the same pace`() {
        val walked = meter(walk { 1.5 }.filter { it.ms !in START + 100_000..START + 114_000 }).whole()
        assertNear(540.0, 0.2, walked.metres)
        assertEquals(96, walked.quality.coveragePercent)
        assertEquals(Grade.FAIR, walked.quality.grade)
        assertEquals(0, walked.stops)
    }

    @Test
    fun `with too much of it unseen there is no measure at all`() {
        assertEquals(Grade.WEAK, meter(walk { 1.5 }.filter { it.ms !in START + 100_000..START + 150_000 }).whole().quality.grade)
        assertEquals(Grade.NOT_ENOUGH, meter(walk { 1.5 }.filter { it.ms !in START + 100_000..START + 190_000 }).whole().quality.grade)
        // Neither when the place came long after the start, or was lost long before the end.
        assertEquals(Grade.NOT_ENOUGH, meter(walk { 1.5 }.filter { it.ms > START + 90_000 }).whole().quality.grade)
        assertEquals(Grade.NOT_ENOUGH, meter(walk { 1.5 }.filter { it.ms < START + 270_000 }).whole().quality.grade)
    }

    @Test
    fun `nothing told is nothing walked`() {
        assertNull(WalkMeter().walked(START, START + 360_000))
        assertNull(meter(listOf(fix(START, 0.0, speed = 1.0))).walked(START, START + 360_000))
        assertNull(meter(walk { 1.5 }).walked(START, START))
        assertNull(meter(walk { 1.5 }).walked(START + 900_000, START + 960_000))
    }

    @Test
    fun `a phone that never tells its speed is measured by its places, and trusted less`() {
        val walked = meter(walk(told = { null }) { 1.5 }).whole()
        assertNear(540.0, 8.0, walked.metres)
        assertEquals(6, walked.minutes.size)
        assertEquals(Grade.FAIR, walked.quality.grade)
        // Whether somebody rested can't be told from places that wander.
        assertNull(walked.stops)
        assertNull(walked.stoppedS)
    }

    @Test
    fun `so is one that always says it stands still`() {
        val walked = meter(walk(told = { 0.0 }) { 1.5 }).whole()
        assertNear(540.0, 25.0, walked.metres)
        assertEquals(Grade.FAIR, walked.quality.grade)
        assertNull(walked.stops)
    }

    @Test
    fun `places alone need a better signal`() {
        assertEquals(Grade.WEAK, meter(walk(told = { null }, accuracyM = 9.0) { 1.5 }).whole().quality.grade)
    }

    @Test
    fun `a speed that is told now and then only is no measure either`() {
        val walked = meter(walk(told = { null }) { 1.5 }.mapIndexed { i, fix -> if (i % 20 == 0) fix.at(3.0) else fix }).whole()
        assertNear(540.0, 8.0, walked.metres)
        assertNull(walked.stops)
    }

    @Test
    fun `a speed nobody walks at is an error of the phone`() {
        val fixes = walk { 1.5 }.mapIndexed { i, fix -> if (i % 50 == 25) fix.at(14.0) else fix }
        assertNear(540.0, 0.5, meter(fixes).whole().metres)
    }

    @Test
    fun `a place that comes twice or too late is left out`() {
        val fixes = walk { 1.5 }
        assertNear(540.0, 0.1, meter(fixes.flatMapIndexed { i, fix -> listOf(fix, fix, fixes[(i - 3).coerceAtLeast(0)].at(3.0)) }).whole().metres)
    }

    @Test
    fun `the less sure the phone is of its place, the less the measure is worth`() {
        assertEquals(Grade.GOOD, meter(walk(accuracyM = 10.0) { 1.5 }).whole().quality.grade)
        assertEquals(Grade.FAIR, meter(walk(accuracyM = 14.0) { 1.5 }).whole().quality.grade)
        assertEquals(Grade.WEAK, meter(walk(accuracyM = 18.0) { 1.5 }).whole().quality.grade)
        assertEquals(Grade.WEAK, meter(walk(accuracyM = null) { 1.5 }).whole().quality.grade)
    }

    @Test
    fun `speed and places that disagree make it worth less`() {
        assertEquals(Grade.FAIR, meter(walk(told = { it * 1.1 }) { 1.5 }).whole().quality.grade)
        assertEquals(Grade.WEAK, meter(walk(told = { it * 1.2 }) { 1.5 }).whole().quality.grade)
    }

    @Test
    fun `a way that goes up or down more than twenty metres is told, and an unsure height isn't`() {
        assertEquals(true, meter(walk(altitudeM = { 760 + it / 14 }) { 1.5 }).whole().hilly)
        assertEquals(false, meter(walk(altitudeM = { 760 + it / 24 }) { 1.5 }).whole().hilly)
        assertEquals(false, meter(walk(altitudeM = { if (it.toInt() % 60 == 30) 800.0 else 760.0 }) { 1.5 }).whole().hilly)
        assertEquals(null, meter(walk { 1.5 }).whole().hilly)
        // Up and down by thirty metres, says a phone that may be twenty metres off.
        val unsure = walk(altitudeM = { 760 + it / 12 }) { 1.5 }.map { it.copy(place = it.place.copy(verticalAccuracyM = 20f)) }
        assertEquals(null, meter(unsure).whole().hilly)
    }

    /** Six hundred walks. What stands here is what came out: the limits are a little wider than the worst that was seen. */
    @Test
    fun `made-up walks come out near the truth, the nearer the better the signal is said to be`() {
        val off = mutableMapOf<Grade, MutableList<Double>>()
        MadeWalk.Way.entries.forEach { way ->
            MadeWalk.Signal.entries.forEach { signal ->
                repeat(50) { seed ->
                    val walk = MadeWalk(seed, way, signal, stops = seed % 3, hole = seed % 2 == 1)
                    val walked = meter(walk.fixes).whole()
                    off.getOrPut(walked.quality.grade) { mutableListOf() } += 100 * (walked.metres / walk.metres - 1)
                }
            }
        }
        fun most(grade: Grade) = off.getValue(grade).map(::abs).sorted().let { it[it.size * 95 / 100] }
        val told = off.mapValues { (grade, errors) -> "${errors.size} walks, 95 in 100 within ${most(grade)}%, on average ${errors.average()}%" }
        println(told)
        assertTrue(most(Grade.GOOD) < 5 && most(Grade.FAIR) < 7 && most(Grade.WEAK) < 13, "$told")
        assertTrue(off.getValue(Grade.GOOD).size > 200 && Grade.NOT_ENOUGH !in off, "$told")
    }

    @Test
    fun `made-up rests are found`() {
        val found = MadeWalk.Signal.entries.associateWith { signal ->
            (0 until 60).count { seed -> MadeWalk(seed, MadeWalk.Way.STRAIGHT, signal, stops = seed % 3).let { it.halts.size == meter(it.fixes).whole().stops } }
        }
        println(found)
        assertTrue(found.getValue(MadeWalk.Signal.OPEN_SKY) >= 59 && found.getValue(MadeWalk.Signal.AMONG_HOUSES) >= 55, "$found")
    }
}
