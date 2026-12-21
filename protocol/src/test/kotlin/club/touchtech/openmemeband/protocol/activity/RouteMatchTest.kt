package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.RouteMatch.Point
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RouteMatchTest {
    // About 11 m between points, going north.
    private val north = List(400) { Point(-30.0 + it * 0.0001, -51.0) }

    @Test
    fun `the same street matches in both directions and with other spacing`() {
        val shifted = north.map { Point(it.lat, it.lon + 0.0002) }.filterIndexed { i, _ -> i % 7 == 0 || i == 399 }
        assertTrue(RouteMatch.same(north, shifted))
        assertTrue(RouteMatch.same(north, shifted.reversed()))
    }

    @Test
    fun `half of it, a parallel street or nothing do not match`() {
        assertFalse(RouteMatch.same(north, north.take(200)))
        assertFalse(RouteMatch.same(north, north.map { Point(it.lat, it.lon + 0.002) }))
        assertFalse(RouteMatch.same(north, emptyList()))
    }
}
