package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class TodayCardOrderTest {
    @Test
    fun `invalid and duplicate entries are removed and new cards remain visible in order`() {
        assertEquals(listOf("stress", "sleep", "energy", "heart", "oxygen", "activity", "active", "light"),
            TodayCardOrder.normalize(listOf("stress", "unknown", "stress")))
        assertEquals(TodayCardOrder.defaults, TodayCardOrder.normalize(emptyList()))
    }

    @Test
    fun `a card newer than the saved order shows up under its neighbour, and stays where it is put`() {
        assertEquals(listOf("activity", "active", "light", "sleep", "energy", "heart", "oxygen", "stress"),
            TodayCardOrder.normalize(listOf("activity", "sleep", "heart", "oxygen", "stress")))
        val moved = listOf("activity", "light", "energy", "active", "sleep", "heart", "oxygen", "stress")
        assertEquals(moved, TodayCardOrder.normalize(moved))
    }

    @Test
    fun `movement respects boundaries without losing other cards`() {
        assertEquals(listOf("sleep", "heart", "energy", "oxygen", "stress", "activity", "active", "light"), TodayCardOrder.move(TodayCardOrder.defaults, "heart", -1))
        assertEquals(TodayCardOrder.defaults, TodayCardOrder.move(TodayCardOrder.defaults, "sleep", -1))
        assertEquals(TodayCardOrder.defaults, TodayCardOrder.move(TodayCardOrder.defaults, "missing", 1))
    }
}
