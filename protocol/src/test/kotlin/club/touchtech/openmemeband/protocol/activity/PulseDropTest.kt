package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery.Drop
import club.touchtech.openmemeband.protocol.activity.PulseFalls.Rest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PulseDropTest {
    private fun rests(count: Int) = PulseFalls(List(count) { Rest(200L * it, 150, 122) }, MetricQuality.of(100, count))
    private fun after(exact: Boolean) = HeartRateRecovery(160, Drop(33, exact), null)

    @Test
    fun `the rests speak for a workout and without enough of them its end does`() {
        assertEquals(PulseDrop(28, 150, inRests = true), PulseDrop.of(rests(4), after(exact = true)))
        assertEquals(PulseDrop(33, 160, inRests = false), PulseDrop.of(rests(3), after(exact = true)))
        assertEquals(PulseDrop(33, 160, inRests = false), PulseDrop.of(null, after(exact = true)))
        // An end read by the minute can be shown, not compared.
        assertNull(PulseDrop.of(rests(3), after(exact = false)))
        assertNull(PulseDrop.of(null, null))
    }

    @Test
    fun `only drops measured the same way and from about as high are held against each other`() {
        val mine = PulseDrop(30, 150, inRests = true)
        val alike = listOf(PulseDrop(20, 140, true), PulseDrop(24, 145, true), PulseDrop(26, 155, true), PulseDrop(28, 160, true))
        assertEquals(UsualDrop(25, 4), UsualDrop.of(mine, alike))
        val others = listOf(PulseDrop(60, 150, false), PulseDrop(60, 139, true), PulseDrop(60, 161, true))
        assertEquals(UsualDrop(25, 4), UsualDrop.of(mine, alike + others))
    }

    @Test
    fun `it takes four workouts to call anything usual`() {
        val mine = PulseDrop(30, 150, inRests = true)
        assertNull(UsualDrop.of(mine, List(3) { mine }))
        assertEquals(UsualDrop(30, 4), UsualDrop.of(mine, List(4) { mine }))
    }

    @Test
    fun `a difference as small as the measure itself varies says nothing`() {
        fun PulseDrop.against(usual: Int) = UsualDrop(usual, 6).differs(this)
        fun drop(bpm: Int) = PulseDrop(bpm, 150, inRests = true)
        // A quarter of it either way.
        assertFalse(drop(49).against(40))
        assertTrue(drop(50).against(40))
        assertFalse(drop(31).against(40))
        assertTrue(drop(30).against(40))
        // And never less than five beats.
        assertFalse(drop(16).against(12))
        assertTrue(drop(17).against(12))
    }
}
