package club.touchtech.openmemeband.protocol.data

import club.touchtech.openmemeband.protocol.data.ExternalDays.Point
import club.touchtech.openmemeband.protocol.data.ExternalDays.Reading
import club.touchtech.openmemeband.protocol.data.ExternalDays.Rule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ExternalDaysTest {
    private fun r(day: Long, hour: Int, value: Double, second: Double? = null, app: String = "a") = Reading(day, day * 86_400 + hour * 3_600, value, second, app)

    @Test
    fun `each rule makes its own number of a day`() {
        val day = listOf(r(10, 8, 70.0), r(10, 20, 72.0))
        assertEquals(72.0, ExternalDays.points(day, 10, 1, 1, Rule.LATEST).single()?.value)
        assertEquals(71.0, ExternalDays.points(day, 10, 1, 1, Rule.AVERAGE).single()?.value)
        assertEquals(142.0, ExternalDays.points(day, 10, 1, 1, Rule.TOTAL).single()?.value)
    }

    @Test
    fun `a day without readings is a gap and doesn't pull a week down`() {
        val readings = listOf(r(8, 8, 120.0, 80.0), r(10, 8, 130.0, 90.0))
        assertEquals(listOf(Point(8, 8, 120.0, 80.0), null, Point(10, 10, 130.0, 90.0)), ExternalDays.points(readings, 10, 3, 1, Rule.LATEST))
        assertEquals(listOf(null, Point(4, 10, 125.0, 85.0)), ExternalDays.points(readings, 10, 2, 7, Rule.LATEST))
    }

    @Test
    fun `a day still adding up stays out of its week's average, unless it is all there is`() {
        val steps = listOf(r(8, 9, 8_000.0, 80.0), r(9, 9, 10_000.0, 100.0), r(10, 9, 500.0, 5.0))
        assertEquals(Point(4, 10, 9_000.0, 90.0), ExternalDays.points(steps, 10, 1, 7, Rule.TOTAL, open = 10).single())
        assertEquals(listOf(8_000.0, 10_000.0, 500.0), ExternalDays.points(steps, 10, 3, 1, Rule.TOTAL, open = 10).map { it?.value })
        assertEquals(Point(4, 10, 500.0, 5.0), ExternalDays.points(steps.takeLast(1), 10, 1, 7, Rule.TOTAL, open = 10).single())
    }

    @Test
    fun `the app with the most days comes first`() {
        assertEquals(listOf("b", "a"), ExternalDays.apps(listOf(r(9, 8, 1.0), r(9, 9, 1.0), r(9, 10, 1.0), r(8, 1, 1.0, app = "b"), r(9, 1, 1.0, app = "b"))))
        assertEquals(listOf("b", "a"), ExternalDays.apps(listOf(r(9, 8, 1.0), r(9, 9, 1.0, app = "b"))))
    }
}
