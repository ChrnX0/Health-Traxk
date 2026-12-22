package club.touchtech.openmemeband.protocol.activity

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class WorkoutSpeedTest {
    private fun run(from: Long, seconds: Int, metres: (Int) -> Double?, speed: Double? = null) =
        List(seconds) { WorkoutSample(from + it, 140, speed, 170, null, metres(it)) }

    @Test
    fun `a run gets its speed from the metres of each second`() {
        val filled = WorkoutSpeed.fill(WorkoutDetails(listOf(run(1_000, 60, { it * 3.0 })))).segments.single()
        filled.forEach { assertEquals(3.0, it.speed!!, 1e-9) }
        assertTrue(WorkoutSpeed.agrees(filled.map { it.speed!! }, 60, 180))
    }

    @Test
    fun `a pause between segments is not slow running`() {
        val filled = WorkoutSpeed.fill(WorkoutDetails(listOf(run(1_000, 20, { it * 3.0 }), run(2_000, 20, { 57 + it * 4.0 }))))
        assertEquals(3.0, filled.segments[0].last().speed!!, 1e-9)
        assertEquals(4.0, filled.segments[1].first().speed!!, 1e-9)
    }

    @Test
    fun `the band's own speed stays and no distance gives none`() {
        val ride = run(1_000, 20, { it * 9.0 }, speed = 5.0)
        assertEquals(ride, WorkoutSpeed.fill(WorkoutDetails(listOf(ride))).segments.single())
        assertNull(WorkoutSpeed.fill(WorkoutDetails(listOf(run(1_000, 20, { null })))).segments.single().first().speed)
    }

    @Test
    fun `speeds that don't add up to the distance are refused`() {
        assertFalse(WorkoutSpeed.agrees(List(100) { 30.0 }, 100, 300))
        assertTrue(WorkoutSpeed.agrees(List(10) { 3.0 }, 100, 300), "some seconds are missing")
        assertTrue(WorkoutSpeed.agrees(List(100) { 3.0 }, 100, null), "nothing to check against")
    }
}
