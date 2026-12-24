package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RouteMeterTest {
    private val meter = RouteMeter(fastest = 12.0)

    /** [north] and [east] in metres from a corner of São Paulo, at [second] of the workout. */
    private fun fix(second: Int, north: Double, east: Double = 0.0, accuracy: Double? = 5.0, speed: Double? = null) = PhoneFix(
        time = 1_700_000_000L + second,
        lat = -23.55 + north / 111_195,
        lon = -46.63 + east / 101_930,
        altitudeM = null, speedMs = speed?.toFloat(), bearing = null, accuracyM = accuracy?.toFloat(), verticalAccuracyM = null,
    )

    private fun assertMetres(expected: Double, slack: Double) =
        assertTrue(abs(meter.metres - expected) <= slack, "expected $expected ± $slack, was ${meter.metres}")

    @Test
    fun `a straight walk adds up to its length`() {
        (0..299).forEach { meter.add(fix(it, north = it * 1.4, speed = 1.4)) }
        assertMetres(418.6, 0.5)
    }

    @Test
    fun `a small sideways shake of each fix makes a run no longer`() {
        (0..600).forEach { meter.add(fix(it, north = it * 3.0, east = if (it % 2 == 0) 0.4 else -0.4, speed = 3.0)) }
        assertMetres(1800.0, 20.0)
    }

    @Test
    fun `standing at a red light adds nothing however much the position drifts`() {
        // It wanders around in a circle of 8 metres, slowly.
        (0..300).forEach { meter.add(fix(it, north = 8 * Math.sin(it / 40.0), east = 8 * Math.cos(it / 40.0), speed = 0.2)) }
        assertMetres(0.0, 0.0)
    }

    @Test
    fun `the way on from a stop counts from where one stood`() {
        meter.add(fix(0, north = 0.0, speed = 0.1))
        (1..60).forEach { meter.add(fix(it, north = 2.0, speed = 0.1)) }
        (61..100).forEach { meter.add(fix(it, north = 2.0 + (it - 60) * 2.5, speed = 2.5)) }
        assertMetres(102.0, 0.5)
    }

    @Test
    fun `a phone that never says how fast it goes still measures`() {
        (0..299).forEach { meter.add(fix(it, north = it * 1.4, speed = null)) }
        assertMetres(418.6, 0.5)
    }

    @Test
    fun `so does one that always says nought`() {
        (0..300).forEach { meter.add(fix(it, north = it * 1.4, speed = 0.0)) }
        assertMetres(420.0, 25.0)
    }

    @Test
    fun `a fix that may be far off is left out`() {
        (0..10).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertFalse(meter.add(fix(11, north = 90.0, accuracy = 80.0, speed = 3.0)))
        (12..20).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertMetres(60.0, 0.5)
    }

    @Test
    fun `the less sure the position the further it has to move`() {
        meter.add(fix(0, north = 0.0, accuracy = 28.0))
        assertFalse(meter.add(fix(8, north = 20.0, accuracy = 28.0)))
        assertTrue(meter.add(fix(12, north = 30.0, accuracy = 28.0)))
    }

    @Test
    fun `a jump there and back is left out`() {
        (0..10).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertFalse(meter.add(fix(11, north = 533.0, speed = 3.0)))
        (12..20).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertMetres(60.0, 0.5)
    }

    @Test
    fun `two jumps to different places are both left out`() {
        (0..10).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertFalse(meter.add(fix(11, north = 533.0, speed = 3.0)))
        assertFalse(meter.add(fix(12, north = -464.0, speed = 3.0)))
        (13..20).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertMetres(60.0, 0.5)
    }

    @Test
    fun `the same false place now and then is never believed`() {
        (0..40).forEach { meter.add(fix(it, north = if (it % 10 == 5) 500.0 else it * 3.0, speed = 3.0)) }
        assertMetres(120.0, 0.5)
    }

    @Test
    fun `a position may move by as much as it was off`() {
        (0..10).forEach { meter.add(fix(it, north = it * 3.0, accuracy = 20.0, speed = 3.0)) }
        // Sure of it at last, it turns out to be 25 m from where it seemed.
        assertTrue(meter.add(fix(11, north = 55.0, accuracy = 5.0, speed = 3.0)))
    }

    @Test
    fun `nobody runs at twenty metres a second but a bike may go downhill so`() {
        val bike = RouteMeter(fastest = 35.0)
        (0..30).forEach {
            meter.add(fix(it, north = it * 20.0, speed = 20.0))
            bike.add(fix(it, north = it * 20.0, speed = 20.0))
        }
        assertMetres(0.0, 0.0)
        assertEquals(600, Math.round(bike.metres))
        // A phone that doesn't say how fast it goes tells it by the places.
        listOf(0, 3, 6, 9).forEach { meter.add(fix(40 + it, north = 800 + it * 20.0)) }
        assertMetres(0.0, 0.0)
    }

    @Test
    fun `a second fix of the same second is left out`() {
        (0..10).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertFalse(meter.add(fix(10, north = 36.0, speed = 3.0)))
        assertMetres(30.0, 0.5)
    }

    @Test
    fun `when the position turns out to be elsewhere the jump doesn't count and the way goes on from there`() {
        (0..10).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        (11..30).forEach { meter.add(fix(it, north = 400 + it * 3.0, speed = 3.0)) }
        // The step from the first fix at the new place to the second is lost with the jump: 30 m before, 54 after.
        assertMetres(84.0, 0.5)
    }

    @Test
    fun `out of a tunnel the straight line counts`() {
        (0..10).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        assertTrue(meter.add(fix(110, north = 330.0, speed = 3.0)))
        assertMetres(330.0, 0.5)
    }

    @Test
    fun `what was gone during a pause doesn't count`() {
        (0..11).forEach { meter.add(fix(it, north = it * 3.0, speed = 3.0)) }
        meter.interrupt()
        (100..110).forEach { meter.add(fix(it, north = 500 + it * 3.0, speed = 3.0)) }
        assertMetres(33.0 + 30.0, 0.5)
    }

    @Test
    fun `the distance grows with every fix and never shrinks`() {
        val shown = (0..100).map {
            // Slowly on, and every other second it seems to be a little back.
            meter.add(fix(it, north = it * 0.6 + if (it % 2 == 0) 0.5 else -0.5, speed = 0.6))
            meter.metres
        }
        assertEquals(shown.sorted(), shown)
        // At walking pace no second passes without a metre or so.
        assertTrue(shown.zipWithNext { a, b -> b - a }.max() < 3)
    }

    @Test
    fun `the first fix is part of the route and the ones it moves on by`() {
        assertEquals(listOf(true, false, true, false, true), listOf(0, 1, 2, 3, 4).map { meter.add(fix(it, north = it * 3.0, speed = 3.0)) })
    }

    @Test
    fun `it goes on from what had been measured`() {
        val later = RouteMeter(fastest = 12.0, metres = 1234.0)
        later.add(fix(0, north = 0.0, speed = 3.0))
        later.add(fix(10, north = 30.0, speed = 3.0))
        assertEquals(1264, Math.round(later.metres))
    }

    @Test
    fun `it goes on from where it was, straight across the time nobody looked`() {
        val later = RouteMeter(fastest = 12.0, metres = 1234.0, from = fix(0, north = 0.0))
        assertTrue(later.add(fix(20, north = 60.0, speed = 3.0)))
        assertEquals(1294, Math.round(later.metres))
        val elsewhere = RouteMeter(fastest = 12.0, metres = 1234.0, from = fix(0, north = 0.0))
        listOf(20, 21, 22).forEach { elsewhere.add(fix(it, north = 9_000.0 + it)) }
        assertEquals(1235, Math.round(elsewhere.metres), "nobody runs nine kilometres in twenty seconds")
    }
}
