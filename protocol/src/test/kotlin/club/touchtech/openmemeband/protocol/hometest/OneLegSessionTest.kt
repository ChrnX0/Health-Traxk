package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.CLOSED
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.OPEN
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg.LEFT
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg.RIGHT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OneLegSessionTest {
    private fun tried(minute: Int, seconds: Double, eyes: OneLegStand.Eyes = OPEN, leg: OneLegStand.Leg = RIGHT, sway: Double? = null) =
        OneLegTry(at = NOON + minute * 60L, eyes, leg, seconds, sway)

    @Test
    fun `tries within half an hour of each other are one session, the newest first`() {
        val sessions = OneLegSession.of(listOf(tried(200, 8.0), tried(0, 10.0), tried(25, 12.0), tried(50, 9.0), tried(81, 30.0)))
        assertEquals(listOf(listOf(8.0), listOf(30.0), listOf(10.0, 12.0, 9.0)), sessions.map { s -> s.tries.map { it.seconds } })
        assertEquals(NOON, sessions.last().at)
        assertTrue(OneLegSession.of(emptyList()).isEmpty())
    }

    @Test
    fun `the best of the tries counts, for open and closed eyes each`() {
        val session = OneLegSession.of(listOf(tried(0, 20.0), tried(1, 31.5, leg = LEFT), tried(2, 25.0), tried(3, 4.0, CLOSED), tried(4, 6.0, CLOSED))).single()
        assertEquals(31.5, session.best(OPEN)?.seconds)
        assertEquals(LEFT, session.best(OPEN)?.leg)
        assertEquals(6.0, session.best(CLOSED)?.seconds)
        assertNull(OneLegSession.of(listOf(tried(0, 20.0))).single().best(CLOSED))
        // Of two as long, the one with the steadier body.
        assertEquals(0.2, OneLegSession.of(listOf(tried(0, 60.0, sway = 0.3), tried(1, 60.0, sway = 0.2), tried(2, 60.0))).single().best(OPEN)?.sway)
    }

    @Test
    fun `three tries with open eyes and then three with closed ones`() {
        val tries = mutableListOf<OneLegTry>()
        val order = generateSequence { OneLegSession.next(tries, NOON + tries.size * 60L)?.also { tries += tried(tries.size, 10.0, it) } }.take(10).toList()
        assertEquals(listOf(OPEN, OPEN, OPEN, CLOSED, CLOSED, CLOSED), order)
        assertNull(OneLegSession.next(tries, NOON + 7 * 60))
        // Half an hour later it begins anew.
        assertEquals(OPEN, OneLegSession.next(tries, NOON + 36 * 60))
        assertEquals(OPEN, OneLegSession.next(emptyList(), NOON))
    }

    @Test
    fun `who stands to the end of the time needs no other try`() {
        assertEquals(CLOSED, OneLegSession.next(listOf(tried(0, 60.0)), NOON + 60))
        assertNull(OneLegSession.next(listOf(tried(0, 60.0), tried(1, 60.0, CLOSED)), NOON + 120))
        assertEquals(CLOSED, OneLegSession.next(listOf(tried(0, 60.0), tried(1, 59.9, CLOSED)), NOON + 120))
    }

    @Test
    fun `one that was deleted is open again`() =
        assertEquals(OPEN, OneLegSession.next(listOf(tried(0, 9.0), tried(1, 9.0), tried(3, 3.0, CLOSED)), NOON + 240))

    private companion object {
        const val NOON = 1_798_000_000L
    }
}
