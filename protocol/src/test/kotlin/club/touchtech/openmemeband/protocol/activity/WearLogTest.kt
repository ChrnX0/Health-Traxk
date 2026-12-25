package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WearLog.Entry
import club.touchtech.openmemeband.protocol.activity.WearLog.Event
import club.touchtech.openmemeband.protocol.activity.WearLog.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WearLogTest {
    @Test
    fun `notes only what changed`() {
        assertNull(WearLog.next(emptyList(), Event.UNKNOWN, 10))
        val on = WearLog.next(emptyList(), Event.ON, 10)!!
        assertNull(WearLog.next(listOf(on), Event.ON, 20))
        assertNull(WearLog.next(listOf(on), Event.OFF, 5))
        assertEquals(Entry(20, Event.OFF), WearLog.next(listOf(on), Event.OFF, 20))
    }

    @Test
    fun `of two changes in one second the later one counts`() {
        val log = listOf(Entry(10, Event.OFF), Entry(10, Event.ON))
        assertEquals(Entry(20, Event.OFF), WearLog.next(log, Event.OFF, 20))
        assertNull(WearLog.next(log, Event.ON, 20))
    }

    @Test
    fun `a disconnection ends what is known`() {
        val log = listOf(Entry(100, Event.OFF), Entry(0, Event.ON), Entry(400, Event.UNKNOWN), Entry(900, Event.ON), Entry(950, Event.OFF), Entry(970, Event.ON))
        assertEquals(listOf(Span(100, 400)), WearLog.offSpans(log, 0, 1_000))
        assertEquals(listOf(Span(200, 300)), WearLog.offSpans(log, 200, 300))
        assertEquals(500, WearLog.knownSeconds(log, 0, 1_000))
        assertEquals(listOf(Span(100, 700)), WearLog.offSpans(log.take(1), 0, 700))
    }

    @Test
    fun `the time on the wrist is told only where all of it is known`() {
        val log = listOf(Entry(0, Event.ON), Entry(100, Event.OFF), Entry(400, Event.ON), Entry(800, Event.UNKNOWN), Entry(900, Event.OFF))
        assertEquals(500, WearLog.wornSeconds(log, 0, 800))
        assertEquals(0, WearLog.wornSeconds(log, 900, 1_000))
        assertNull(WearLog.wornSeconds(log, 0, 801))
        assertNull(WearLog.wornSeconds(log, -1, 100))
        assertNull(WearLog.wornSeconds(emptyList(), 0, 100))
    }
}
