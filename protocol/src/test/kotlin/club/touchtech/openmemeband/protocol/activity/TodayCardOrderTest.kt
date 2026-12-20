package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class TodayCardOrderTest {
    @Test
    fun `invalid and duplicate entries are removed and new cards remain visible in order`() {
        assertEquals(listOf("stress", "sleep", "heart", "oxygen", "activity"),
            TodayCardOrder.normalize(listOf("stress", "unknown", "stress")))
        assertEquals(TodayCardOrder.defaults, TodayCardOrder.normalize(emptyList()))
    }

    @Test
    fun `movement respects boundaries without losing other cards`() {
        assertEquals(listOf("heart", "sleep", "oxygen", "stress", "activity"), TodayCardOrder.move(TodayCardOrder.defaults, "heart", -1))
        assertEquals(TodayCardOrder.defaults, TodayCardOrder.move(TodayCardOrder.defaults, "sleep", -1))
        assertEquals(TodayCardOrder.defaults, TodayCardOrder.move(TodayCardOrder.defaults, "missing", 1))
    }
}
