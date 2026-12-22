package club.touchtech.openmemeband.protocol.activity

import kotlin.math.cos
import kotlin.math.hypot

/** Whether two recorded routes went the same way (idea 058), in either direction. */
public object RouteMatch {
    public data class Point(val lat: Double, val lon: Double)

    /** GPS under trees or between buildings strays tens of metres, so near counts as the same street. */
    private const val NEAR_METERS = 60.0
    private const val SHARE = 0.85
    private const val MAX_POINTS = 200
    private const val METERS_PER_DEGREE = 111_320.0

    /** At least [SHARE] of each route runs near the other: a shorter piece of a longer route doesn't match. */
    public fun same(a: List<Point>, b: List<Point>): Boolean {
        if (a.size < 2 || b.size < 2) return false
        val first = thin(a)
        val second = thin(b)
        return shareNear(first, second) >= SHARE && shareNear(second, first) >= SHARE
    }

    private fun thin(points: List<Point>): List<Point> {
        if (points.size <= MAX_POINTS) return points
        val step = points.lastIndex / (MAX_POINTS - 1).toDouble()
        return List(MAX_POINTS) { points[(it * step).toInt().coerceAtMost(points.lastIndex)] }
    }

    private fun shareNear(points: List<Point>, line: List<Point>): Double =
        points.count { p -> (1 until line.size).any { distance(p, line[it - 1], line[it]) <= NEAR_METERS } } / points.size.toDouble()

    /** Metres from [p] to the stretch between [a] and [b], on a flat patch around [p]. */
    private fun distance(p: Point, a: Point, b: Point): Double {
        val east = METERS_PER_DEGREE * cos(Math.toRadians(p.lat))
        val ax = (a.lon - p.lon) * east
        val ay = (a.lat - p.lat) * METERS_PER_DEGREE
        val dx = (b.lon - a.lon) * east
        val dy = (b.lat - a.lat) * METERS_PER_DEGREE
        val length = dx * dx + dy * dy
        val at = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
        return hypot(ax + at * dx, ay + at * dy)
    }
}
