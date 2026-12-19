package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

class RoutePrivacyTest {
    @Test
    fun `returning through a hidden zone creates a break in the exported path`() {
        val linear = listOf(0, 250, 400, 200, 600, 720, 920, 1200)
        assertEquals(listOf(2..2, 4..5), RoutePrivacy.segments(linear.size, 300.0) { a, b ->
            abs(linear[a] - linear[b]).toDouble()
        })
    }

    @Test
    fun `a short route can be fully private`() {
        val linear = listOf(0, 200, 400)
        assertEquals(emptyList(), RoutePrivacy.segments(linear.size, 250.0) { a, b ->
            abs(linear[a] - linear[b]).toDouble()
        })
    }

    @Test
    fun `no position callback for an empty route`() {
        assertEquals(emptyList(), RoutePrivacy.segments(0, 300.0) { _, _ -> error("No points") })
    }
}
