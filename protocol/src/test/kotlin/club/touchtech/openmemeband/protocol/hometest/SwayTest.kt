package club.touchtech.openmemeband.protocol.hometest

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SwayTest {
    /** A phone held upright, told of [everyMs] from 0 to [seconds], with something added to what gravity does. */
    private fun sway(seconds: Double, everyMs: Long = 20, x: (Double) -> Double = { 0.0 }, z: (Double) -> Double = { 0.0 }) = Sway().apply {
        (0..(seconds * 1000).toLong() step everyMs).forEach { ms ->
            val t = ms / 1000.0
            add(ms, x(t).toFloat(), 9.81f, z(t).toFloat())
        }
    }

    private fun Sway.of(from: Double, to: Double) = between((from * 1000).toLong(), (to * 1000).toLong())

    @Test
    fun `who stands like a post doesn't sway`() {
        assertEquals(0.0, assertNotNull(sway(20.0).of(0.0, 20.0)), 1e-4)
    }

    @Test
    fun `it is how far the push of the body is from its mean, whichever way it goes`() {
        // Once a second to and fro: the root of the mean square of a sine is its height by the root of two.
        assertEquals(0.2 / sqrt(2.0), assertNotNull(sway(32.0, x = { 0.2 * sin(2 * PI * it) }).of(0.0, 32.0)), 0.004)
        assertEquals(0.2 / sqrt(2.0), assertNotNull(sway(32.0, z = { 0.2 * sin(2 * PI * it) }).of(0.0, 32.0)), 0.004)
        assertEquals(0.2, assertNotNull(sway(32.0, { 0.2 * sin(2 * PI * it) }, { 0.2 * sin(2 * PI * it) })), 0.006)
    }

    private fun sway(seconds: Double, x: (Double) -> Double, z: (Double) -> Double) = sway(seconds, 20, x, z).of(0.0, seconds)

    @Test
    fun `lifting the foot and coming down again don't count`() {
        val bumps = sway(20.0, x = { if (it < 1.0 || it > 19.0) 3 * sin(20 * it) else 0.0 })
        assertEquals(0.0, assertNotNull(bumps.of(0.0, 20.0)), 1e-3)
        assertTrue(assertNotNull(bumps.of(-1.0, 21.0)) > 0.5)
    }

    @Test
    fun `leaning over little by little is no swaying`() {
        val leaning = assertNotNull(sway(60.0, x = { it / 60 }).of(0.0, 60.0))
        assertTrue(leaning < 0.02, "$leaning")
    }

    @Test
    fun `a short try and a long one with the same swaying say the same`() {
        val all = sway(60.0, x = { 0.1 * sin(2 * PI * 0.8 * it) })
        val short = assertNotNull(all.of(0.0, 8.0))
        val long = assertNotNull(all.of(0.0, 60.0))
        assertEquals(1.0, short / long, 0.05)
    }

    @Test
    fun `too short a try, too few readings or a hole in them say nothing`() {
        assertNull(sway(30.0).of(0.0, 4.9))
        assertNotNull(sway(30.0).of(0.0, 5.0))
        assertNull(sway(30.0, everyMs = 60).of(0.0, 30.0))
        assertNull(Sway().between(0, 20_000))
        val hole = Sway().apply { (0L..20_000L step 20).filter { it !in 9_000..9_600 }.forEach { add(it, 0f, 9.81f, 0f) } }
        assertNull(hole.between(0, 20_000))
        assertNotNull(hole.between(10_000, 20_000))
        // The phone began to tell late, or stopped early.
        assertNull(sway(12.0).of(0.0, 20.0))
    }
}
